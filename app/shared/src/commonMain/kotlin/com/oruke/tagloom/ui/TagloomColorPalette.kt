package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.SemanticColorTokens
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 描述 Anytype 风格语义调色盘中的单个颜色项（浅色与深色模式均满足 >= 4.5:1 对比度）。
 */
internal data class TagloomColorSwatch(
    /** 写入加密工作区 schema 的稳定颜色 token。 */
    val token: String,
    /** 本地化颜色名称资源。 */
    val labelRes: StringResource,
    /** 浅色模式下色点指示色。 */
    val dotLight: Color,
    /** 深色模式下色点指示色。 */
    val dotDark: Color,
    /** 浅色模式下柔彩芯片底色。 */
    val containerLight: Color,
    /** 浅色模式下高对比前景色。 */
    val contentLight: Color,
    /** 浅色模式下柔彩芯片细描边色。 */
    val borderLight: Color,
    /** 深色模式下低饱和深色底色。 */
    val containerDark: Color,
    /** 深色模式下明亮易读前景色。 */
    val contentDark: Color,
    /** 深色模式下细描边色。 */
    val borderDark: Color,
)

/**
 * 解析后的芯片四色组合（底色、文字/图标色、细描边色与指示圆点色）。
 */
internal data class TagloomChipColors(
    /** 芯片或徽章背景色。 */
    val container: Color,
    /** 芯片文字与图标前景色。 */
    val content: Color,
    /** 芯片 1dp 细描边色。 */
    val border: Color,
    /** 菜单色点或图标点缀色。 */
    val dot: Color,
)

/**
 * Tagloom 全局统一的 Anytype 10 色语义调色盘。
 *
 * 同时服务于普通 `#标签`、`select`、`multi-select`、`cascader` 选项以及 `Supertag / 笔记类型`，
 * 并向下兼容历史内置 token（`priority-high`、`status-active`、`status-success`）。
 */
internal object TagloomColorPalette {
    /** 全部 10 个可选柔彩色项，按中性灰 + 色相顺时针排列。 */
    val swatches: List<TagloomColorSwatch> = listOf(
        TagloomColorSwatch(
            token = "gray",
            labelRes = Res.string.editor_color_gray,
            dotLight = Color(0xFF71717A),
            dotDark = Color(0xFFA1A1AA),
            containerLight = Color(0xFFF1F2F4),
            contentLight = Color(0xFF3F3F46),
            borderLight = Color(0xFFD9DCE2),
            containerDark = Color(0xFF26272E),
            contentDark = Color(0xFFD4D4D8),
            borderDark = Color(0xFF3B3D47),
        ),
        TagloomColorSwatch(
            token = "red",
            labelRes = Res.string.editor_color_red,
            dotLight = Color(0xFFE5484D),
            dotDark = Color(0xFFF87171),
            containerLight = Color(0xFFFEECEB),
            contentLight = Color(0xFFB42318),
            borderLight = Color(0xFFF7C6C2),
            containerDark = Color(0xFF3A1B1E),
            contentDark = Color(0xFFFDA4AF),
            borderDark = Color(0xFF5F2A30),
        ),
        TagloomColorSwatch(
            token = "orange",
            labelRes = Res.string.editor_color_orange,
            dotLight = Color(0xFFF76B15),
            dotDark = Color(0xFFFB923C),
            containerLight = Color(0xFFFFF1E5),
            contentLight = Color(0xFFB54708),
            borderLight = Color(0xFFFAD4B4),
            containerDark = Color(0xFF3A2315),
            contentDark = Color(0xFFFDBA74),
            borderDark = Color(0xFF5E3820),
        ),
        TagloomColorSwatch(
            token = "yellow",
            labelRes = Res.string.editor_color_yellow,
            dotLight = Color(0xFFEAB308),
            dotDark = Color(0xFFFACC15),
            containerLight = Color(0xFFFEF7DB),
            contentLight = Color(0xFF8C5B00),
            borderLight = Color(0xFFF4DC89),
            containerDark = Color(0xFF352B12),
            contentDark = Color(0xFFFDE047),
            borderDark = Color(0xFF57461C),
        ),
        TagloomColorSwatch(
            token = "green",
            labelRes = Res.string.editor_color_green,
            dotLight = Color(0xFF22A06B),
            dotDark = Color(0xFF4ADE80),
            containerLight = Color(0xFFE8F8EE),
            contentLight = Color(0xFF157347),
            borderLight = Color(0xFFB6E5C8),
            containerDark = Color(0xFF152E22),
            contentDark = Color(0xFF86EFAC),
            borderDark = Color(0xFF234E39),
        ),
        TagloomColorSwatch(
            token = "teal",
            labelRes = Res.string.editor_color_teal,
            dotLight = Color(0xFF14B8A6),
            dotDark = Color(0xFF2DD4BF),
            containerLight = Color(0xFFE6F7F6),
            contentLight = Color(0xFF0F766E),
            borderLight = Color(0xFFB0E2DE),
            containerDark = Color(0xFF142E2E),
            contentDark = Color(0xFF5EEAD4),
            borderDark = Color(0xFF204D4D),
        ),
        TagloomColorSwatch(
            token = "blue",
            labelRes = Res.string.editor_color_blue,
            dotLight = Color(0xFF3B82F6),
            dotDark = Color(0xFF60A5FA),
            containerLight = Color(0xFFEAF3FF),
            contentLight = Color(0xFF1D4ED8),
            borderLight = Color(0xFFBCD7FE),
            containerDark = Color(0xFF172540),
            contentDark = Color(0xFF93C5FD),
            borderDark = Color(0xFF253E6B),
        ),
        TagloomColorSwatch(
            token = "indigo",
            labelRes = Res.string.editor_color_indigo,
            dotLight = Color(0xFF6366F1),
            dotDark = Color(0xFF818CF8),
            containerLight = Color(0xFFEEF0FF),
            contentLight = Color(0xFF4338CA),
            borderLight = Color(0xFFC8CEFE),
            containerDark = Color(0xFF1F2142),
            contentDark = Color(0xFFA5B4FC),
            borderDark = Color(0xFF33376E),
        ),
        TagloomColorSwatch(
            token = "purple",
            labelRes = Res.string.editor_color_purple,
            dotLight = Color(0xFF8B5CF6),
            dotDark = Color(0xFFA78BFA),
            containerLight = Color(0xFFF4ECFF),
            contentLight = Color(0xFF6D28D9),
            borderLight = Color(0xFFDBC4FE),
            containerDark = Color(0xFF291D3D),
            contentDark = Color(0xFFC4B5FD),
            borderDark = Color(0xFF432F65),
        ),
        TagloomColorSwatch(
            token = "pink",
            labelRes = Res.string.editor_color_pink,
            dotLight = Color(0xFFEC4899),
            dotDark = Color(0xFFF472B6),
            containerLight = Color(0xFFFCEBF4),
            contentLight = Color(0xFFBE185D),
            borderLight = Color(0xFFF5BFDB),
            containerDark = Color(0xFF3A1A2C),
            contentDark = Color(0xFFF9A8D4),
            borderDark = Color(0xFF602948),
        ),
    )

    /** 供自由新建标签与选项自动轮换分配的 9 个有彩色 token。 */
    val autoCycleTokens: List<String> = SemanticColorTokens.AUTO_CYCLE

    private val swatchesByToken: Map<String, TagloomColorSwatch> = swatches.associateBy(TagloomColorSwatch::token)

    /**
     * 把协议中的颜色 token（含旧版内置语义色）归一化为 10 色标准 token。
     *
     * @param rawToken 属性选项或笔记类型上保存的原始 `colorToken`。
     * @return 标准 10 色之一；为空或未识别时返回 `null` 表示使用默认中性色。
     */
    fun normalizeToken(rawToken: String?): String? = SemanticColorTokens.normalize(rawToken)

    /**
     * 按标准或兼容 token 查找对应色项定义。
     *
     * @param rawToken 原始颜色 token。
     * @return 命中的 [TagloomColorSwatch]；默认中性或未知 token 返回 `null`。
     */
    fun swatchFor(rawToken: String?): TagloomColorSwatch? = normalizeToken(rawToken)?.let(swatchesByToken::get)

    /**
     * 为新创建的自由标签或选项确定性地挑选下一个分布最均衡的柔彩色 token。
     *
     * 优先选择当前目录中出现次数最少的有彩色，避免相邻新建的标签撞色。
     *
     * @param existingTokens 已有选项的颜色 token 列表。
     * @return 推荐分配的标准颜色 token。
     */
    fun nextAutoColorToken(existingTokens: Collection<String?>): String =
        SemanticColorTokens.nextAutoColorToken(existingTokens)
}

/**
 * 按当前浅色/深色主题解析任意颜色 token 对应的芯片四色。
 *
 * @param colorToken 属性选项、普通标签或超级标签的 `colorToken`；为空表示默认中性态。
 * @return 当前主题下可直接用于芯片、徽章与色点的 [TagloomChipColors]。
 */
@Composable
internal fun resolveTagloomChipColors(colorToken: String?): TagloomChipColors {
    val dark = isTagloomDarkTheme()
    val swatch = TagloomColorPalette.swatchFor(colorToken)
    if (swatch != null) {
        return if (dark) {
            TagloomChipColors(
                container = swatch.containerDark,
                content = swatch.contentDark,
                border = swatch.borderDark,
                dot = swatch.dotDark,
            )
        } else {
            TagloomChipColors(
                container = swatch.containerLight,
                content = swatch.contentLight,
                border = swatch.borderLight,
                dot = swatch.dotLight,
            )
        }
    }
    val scheme = MaterialTheme.colorScheme
    return TagloomChipColors(
        container = scheme.surfaceContainer,
        content = scheme.onSurfaceVariant,
        border = scheme.outlineVariant,
        dot = scheme.outline,
    )
}

/**
 * 渲染下拉菜单行尾或配置行内的行内颜色圆点触发器，点击后弹出 Anytype 风格 10 色 + 默认色板。
 *
 * @param colorToken 当前已选颜色 token；为空表示默认中性色。
 * @param onSelectColor 用户选择新颜色（或 `null` 恢复默认）时的回调。
 * @param enabled 是否允许修改颜色。
 * @param triggerTestTag 供自动化测试定位触发按钮的 tag。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun InlineColorSwatchTrigger(
    colorToken: String?,
    onSelectColor: (String?) -> Unit,
    enabled: Boolean = true,
    triggerTestTag: String? = null,
    modifier: Modifier = Modifier,
) {
    var paletteOpen by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val resolved = resolveTagloomChipColors(colorToken)
    val hasExplicitColor = TagloomColorPalette.swatchFor(colorToken) != null
    val chooseLabel = stringResource(Res.string.editor_color_choose)

    Box(modifier = modifier) {
        val bg by animateFlatInteractiveSurfaceColor(
            hovered = hovered && enabled,
            selected = paletteOpen,
            onChromeContainer = false,
        )
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(bg)
                .hoverable(interaction, enabled = enabled)
                .tagloomHandPointer(enabled)
                .clickable(enabled = enabled, role = Role.Button) { paletteOpen = true }
                .semantics { contentDescription = chooseLabel }
                .then(if (triggerTestTag != null) Modifier.testTag(triggerTestTag) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            if (hasExplicitColor) {
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(resolved.dot)
                        .border(1.dp, resolved.border, CircleShape),
                )
            } else {
                NeutralSwatchCircle(size = 11.dp)
            }
        }

        TagloomDropdownMenu(
            expanded = paletteOpen,
            onDismissRequest = { paletteOpen = false },
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = chooseLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TagloomColorSwatchGrid(
                    selectedToken = colorToken,
                    onSelectColor = { next ->
                        paletteOpen = false
                        onSelectColor(next)
                    },
                )
            }
        }
    }
}

/**
 * 渲染 Anytype 风格紧凑 11 格色板（默认无色 + 10 个语义柔彩色），可用于弹窗菜单或属性/类型编辑表单。
 *
 * @param selectedToken 当前选中的颜色 token；为空表示默认无色。
 * @param onSelectColor 选中某个颜色或清空回默认时的回调。
 * @param enabled 是否允许交互。
 * @param swatchSize 单个圆点直径。
 * @param modifier 外部修饰符。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagloomColorSwatchGrid(
    selectedToken: String?,
    onSelectColor: (String?) -> Unit,
    enabled: Boolean = true,
    swatchSize: Dp = 20.dp,
    modifier: Modifier = Modifier,
) {
    val normalizedSelected = TagloomColorPalette.normalizeToken(selectedToken)
    val dark = isTagloomDarkTheme()
    val defaultLabel = stringResource(Res.string.editor_color_default)

    FlowRow(
        modifier = modifier,
        maxItemsInEachRow = 6,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SwatchDotButton(
            selected = normalizedSelected == null,
            label = defaultLabel,
            enabled = enabled,
            size = swatchSize,
            testTagValue = "color-swatch-default",
            onClick = { onSelectColor(null) },
        ) {
            NeutralSwatchCircle(size = swatchSize - 6.dp)
        }
        TagloomColorPalette.swatches.forEach { swatch ->
            val label = stringResource(swatch.labelRes)
            val dotColor = if (dark) swatch.dotDark else swatch.dotLight
            SwatchDotButton(
                selected = normalizedSelected == swatch.token,
                label = label,
                enabled = enabled,
                size = swatchSize,
                testTagValue = "color-swatch-${swatch.token}",
                onClick = { onSelectColor(swatch.token) },
            ) {
                Box(
                    modifier = Modifier
                        .size(swatchSize - 6.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
    }
}

/**
 * 渲染单个色板按钮，悬停微亮并给选中态绘制清晰外环。
 *
 * @param selected 当前是否为选中色。
 * @param label 无障碍颜色名称。
 * @param enabled 是否允许点击。
 * @param size 按钮外径。
 * @param testTagValue 自动化测试定位标识。
 * @param onClick 点击回调。
 * @param dotContent 内部色点图形。
 */
@Composable
private fun SwatchDotButton(
    selected: Boolean,
    label: String,
    enabled: Boolean,
    size: Dp,
    testTagValue: String,
    onClick: () -> Unit,
    dotContent: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val ringColor = when {
        selected -> MaterialTheme.colorScheme.primary
        hovered && enabled -> MaterialTheme.colorScheme.outline
        else -> Color.Transparent
    }
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = ringColor,
                shape = CircleShape,
            )
            .hoverable(interaction, enabled = enabled)
            .tagloomHandPointer(enabled)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag(testTagValue),
        contentAlignment = Alignment.Center,
    ) {
        dotContent()
    }
}

/**
 * 绘制「默认无色」空心带斜线的极简圆形色点，在浅深主题下均一眼可辨。
 *
 * @param size 图形尺寸。
 */
@Composable
private fun NeutralSwatchCircle(size: Dp) {
    val strokeColor = MaterialTheme.colorScheme.outline
    val fillColor = MaterialTheme.colorScheme.surfaceContainer
    Canvas(modifier = Modifier.size(size)) {
        val radius = this.size.minDimension / 2f
        drawCircle(color = fillColor, radius = radius)
        drawCircle(
            color = strokeColor,
            radius = radius - 0.6.dp.toPx(),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.1.dp.toPx()),
        )
        val inset = radius * 0.42f
        drawLine(
            color = strokeColor,
            start = Offset(center.x - inset, center.y + inset),
            end = Offset(center.x + inset, center.y - inset),
            strokeWidth = 1.1.dp.toPx(),
        )
    }
}

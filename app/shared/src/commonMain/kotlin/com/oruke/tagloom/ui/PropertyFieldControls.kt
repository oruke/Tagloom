package com.oruke.tagloom.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.core.model.LinkUrl
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*
import kotlin.math.roundToInt

/**
 * 紧凑型布尔开关控件，替代视觉偏重的默认 Material Checkbox。
 *
 * 在笔记属性行与默认值配置中展示状态文本与悬停清除动作；在表格单元格中仅渲染紧凑胶囊开关。
 *
 * @param value 当前布尔值；null 表示未设置。
 * @param editable 是否允许切换。
 * @param variant 容器密度变体。
 * @param onChange 值变更回调；null 表示清除。
 * @param modifier 外部布局与测试修饰符。
 */
@Composable
internal fun CompactBooleanSwitchControl(
    value: Boolean?,
    editable: Boolean,
    variant: PropertyFieldVariant = PropertyFieldVariant.METADATA_ROW,
    onChange: (Boolean?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val checked = value == true
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val thumbOffset by animateDpAsState(targetValue = if (checked) 15.dp else 2.dp)
    val trackColor = when {
        checked -> MaterialTheme.colorScheme.primary
        value == false -> MaterialTheme.colorScheme.outlineVariant
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }

    Row(
        modifier = modifier.hoverable(interaction),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .width(34.dp)
                .height(19.dp)
                .clip(CircleShape)
                .background(if (editable) trackColor else trackColor.copy(alpha = 0.55f))
                .clickable(enabled = editable, role = Role.Switch) { onChange(!checked) }
                .testTag("property-boolean-switch"),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .size(15.dp)
                    .clip(CircleShape)
                    .background(if (checked) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.surface),
            )
        }
        if (variant != PropertyFieldVariant.TABLE_CELL) {
            Text(
                text = when (value) {
                    true -> stringResource(Res.string.editor_boolean_true)
                    false -> stringResource(Res.string.editor_boolean_false)
                    null -> stringResource(Res.string.property_boolean_unset)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            if (value != null && editable && hovered) {
                MetadataInlineAction(
                    label = stringResource(Res.string.editor_action_clear),
                    enabled = true,
                    onClick = { onChange(null) },
                )
            }
        }
    }
}

/**
 * 统一数值属性控件，支持内联输入、失焦或 Enter 自动提交、Esc 撤销及悬停增减步进按钮。
 *
 * @param valueText 当前规范数值文本；空串表示未设置。
 * @param editable 是否允许编辑。
 * @param variant 容器密度变体。
 * @param onCommit 提交草稿文本；返回 true 表示校验通过，false 表示非法数值需保留草稿提示。
 * @param modifier 外部布局与测试修饰符。
 */
@Composable
internal fun NumberStepperControl(
    valueText: String,
    editable: Boolean,
    variant: PropertyFieldVariant = PropertyFieldVariant.METADATA_ROW,
    onCommit: (String) -> Boolean,
    modifier: Modifier = Modifier,
) {
    var draft by remember(valueText) { mutableStateOf(valueText) }
    var invalid by remember(valueText) { mutableStateOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val invalidError = stringResource(Res.string.editor_error_invalid_property_value)

    /**
     * 将当前草稿提交给上层状态；未改动时跳过写入以避免无意义的加密事务。
     */
    fun commitCurrent() {
        if (draft.trim() == valueText.trim()) {
            invalid = false
            return
        }
        invalid = !onCommit(draft)
    }

    /**
     * 按步进量调整当前数值并立即提交，整数保持整数格式展示。
     *
     * @param delta 步进增量（+1.0 或 -1.0）。
     */
    fun stepBy(delta: Double) {
        val current = draft.trim().toDoubleOrNull() ?: 0.0
        val next = current + delta
        val formatted = formatNumberStepValue(next)
        draft = formatted
        invalid = !onCommit(formatted)
    }

    Column(modifier = modifier.fillMaxWidth().hoverable(hoverSource)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicTextField(
                value = draft,
                onValueChange = { next ->
                    draft = next
                    invalid = false
                },
                readOnly = !editable,
                singleLine = true,
                textStyle = (if (variant == PropertyFieldVariant.TABLE_CELL) {
                    MaterialTheme.typography.bodySmall
                } else {
                    MaterialTheme.typography.bodyMedium
                }).copy(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFeatureSettings = "tnum",
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = if (variant == PropertyFieldVariant.TABLE_CELL) 2.dp else 4.dp)
                    .onFocusChanged { focusState ->
                        if (hadFocus && !focusState.isFocused && editable) {
                            commitCurrent()
                        }
                        hadFocus = focusState.isFocused
                    }
                    .onPreviewKeyEvent { event ->
                        if (!editable || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (event.key) {
                            Key.Enter, Key.NumPadEnter -> {
                                commitCurrent()
                                true
                            }
                            Key.Escape -> {
                                draft = valueText
                                invalid = false
                                true
                            }
                            else -> false
                        }
                    },
                decorationBox = { inner ->
                    Box {
                        if (draft.isBlank()) {
                            Text(
                                text = if (variant == PropertyFieldVariant.TABLE_CELL) "—" else stringResource(Res.string.editor_property_number_placeholder),
                                style = if (variant == PropertyFieldVariant.TABLE_CELL) {
                                    MaterialTheme.typography.bodySmall
                                } else {
                                    MaterialTheme.typography.bodyMedium
                                },
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    }
                },
            )
            if (editable && (hovered || hadFocus) && variant != PropertyFieldVariant.TABLE_CELL) {
                CompactStepperChip(
                    symbol = "−",
                    description = stringResource(Res.string.property_number_decrease),
                    onClick = { stepBy(-1.0) },
                )
                CompactStepperChip(
                    symbol = "+",
                    description = stringResource(Res.string.property_number_increase),
                    onClick = { stepBy(1.0) },
                )
            }
        }
        if (invalid && variant != PropertyFieldVariant.TABLE_CELL) {
            Text(
                text = invalidError,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * 渲染数值步进按钮胶囊。
 *
 * @param symbol 按钮符号（− 或 +）。
 * @param description 无障碍说明。
 * @param onClick 点击动作。
 */
@Composable
private fun CompactStepperChip(
    symbol: String,
    description: String,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .size(22.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(4.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = symbol,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 统一 URL 与 Email 属性控件，提供非阻塞格式提示、快捷打开/发邮件与一键复制操作。
 *
 * @param value 当前文本值。
 * @param isUrl true 表示 URL 链接，false 表示 Email 邮箱。
 * @param editable 是否允许编辑。
 * @param variant 容器密度变体。
 * @param onValueChange 值变更回调。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun UrlEmailPropertyControl(
    value: String,
    isUrl: Boolean,
    editable: Boolean,
    variant: PropertyFieldVariant = PropertyFieldVariant.METADATA_ROW,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val hoverSource = remember { MutableInteractionSource() }
    val hovered by hoverSource.collectIsHoveredAsState()
    val trimmed = value.trim()
    val parsedUrl = if (isUrl) LinkUrl.parse(trimmed) else null
    val emailValid = !isUrl && trimmed.isNotEmpty() && EMAIL_PATTERN.matches(trimmed)
    val formatWarning = when {
        trimmed.isEmpty() -> null
        isUrl && parsedUrl == null -> stringResource(Res.string.property_url_invalid)
        !isUrl && !emailValid -> stringResource(Res.string.property_email_invalid)
        else -> null
    }
    val textStyle = if (variant == PropertyFieldVariant.TABLE_CELL) {
        MaterialTheme.typography.bodySmall
    } else {
        MaterialTheme.typography.bodyMedium
    }

    Column(modifier = modifier.fillMaxWidth().hoverable(hoverSource)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                readOnly = !editable,
                singleLine = true,
                textStyle = textStyle.copy(
                    color = if (parsedUrl != null || emailValid) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = if (variant == PropertyFieldVariant.TABLE_CELL) 2.dp else 4.dp),
                decorationBox = { inner ->
                    Box {
                        if (value.isBlank()) {
                            Text(
                                text = "—",
                                style = textStyle,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        inner()
                    }
                },
            )
            if (trimmed.isNotEmpty() && (hovered || variant == PropertyFieldVariant.METADATA_ROW)) {
                if (isUrl && parsedUrl != null) {
                    CompactTrailingActionIcon(
                        iconRes = Res.drawable.ic_open_external,
                        description = stringResource(Res.string.link_open_web),
                        onClick = { runCatching { uriHandler.openUri(parsedUrl.value) } },
                    )
                } else if (!isUrl && emailValid) {
                    CompactTrailingActionIcon(
                        iconRes = Res.drawable.ic_mail,
                        description = stringResource(Res.string.property_email_compose),
                        onClick = { runCatching { uriHandler.openUri("mailto:$trimmed") } },
                    )
                }
                if (hovered) {
                    CompactTrailingActionIcon(
                        iconRes = Res.drawable.ic_copy,
                        description = stringResource(Res.string.property_copy_value),
                        onClick = { clipboard.setText(AnnotatedString(trimmed)) },
                    )
                }
            }
        }
        if (formatWarning != null && variant != PropertyFieldVariant.TABLE_CELL) {
            Text(
                text = formatWarning,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/**
 * 渲染 URL / Email 尾部的紧凑图标快捷动作。
 *
 * @param iconRes 矢量图标资源。
 * @param description 无障碍与提示说明。
 * @param onClick 点击动作。
 */
@Composable
private fun CompactTrailingActionIcon(
    iconRes: org.jetbrains.compose.resources.DrawableResource,
    description: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(4.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = description,
            modifier = Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 5 星评分属性控件（1..5）。
 *
 * 悬停预览星级；点击目标星级立即写入，再次点击当前已选星级可一键清除为空。
 *
 * @param rating 当前评分（1..5）；null 表示未评分。
 * @param editable 是否允许编辑。
 * @param variant 容器密度变体。
 * @param onChange 评分变更回调；null 表示清除。
 * @param modifier 外部布局与测试修饰符。
 */
@Composable
internal fun RatingStarControl(
    rating: Int?,
    editable: Boolean,
    variant: PropertyFieldVariant = PropertyFieldVariant.METADATA_ROW,
    onChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeRating = rating?.coerceIn(1, 5)
    var hoveredStar by remember { mutableStateOf<Int?>(null) }
    val effectiveStars = hoveredStar ?: activeRating ?: 0
    val starSize = if (variant == PropertyFieldVariant.TABLE_CELL) 15.dp else 18.dp
    val activeStarColor = Color(0xFFF59E0B)

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (star in 1..5) {
            val starInteraction = remember(star) { MutableInteractionSource() }
            val starHovered by starInteraction.collectIsHoveredAsState()
            if (starHovered && editable) {
                hoveredStar = star
            } else if (hoveredStar == star && !starHovered) {
                hoveredStar = null
            }
            val filled = star <= effectiveStars
            val desc = stringResource(Res.string.property_rating_value, star)
            Box(
                modifier = Modifier
                    .size(starSize + 6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .hoverable(starInteraction)
                    .clickable(enabled = editable, role = Role.Button) {
                        val next = if (activeRating == star) null else star
                        onChange(next)
                    }
                    .semantics { contentDescription = desc }
                    .testTag("rating-star-$star"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(if (filled) Res.drawable.ic_star_filled else Res.drawable.ic_star),
                    contentDescription = desc,
                    modifier = Modifier.size(starSize),
                    tint = if (filled) {
                        activeStarColor
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    },
                )
            }
        }
        if (activeRating != null && variant != PropertyFieldVariant.TABLE_CELL) {
            Text(
                text = "$activeRating/5",
                modifier = Modifier.padding(start = 6.dp),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * 进度百分比属性控件（0..100）。
 *
 * 行内展示圆角进度条与百分比数值；点击展开锚定弹层，支持连续滑块、精确数值输入、
 * `0% / 25% / 50% / 75% / 100%` 快捷按钮和清除动作。
 *
 * @param percent 当前百分比（0..100）；null 表示未设置。
 * @param editable 是否允许编辑。
 * @param variant 容器密度变体。
 * @param onChange 新百分比回调；null 表示清除。
 * @param modifier 外部布局与测试修饰符。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProgressBarControl(
    percent: Int?,
    editable: Boolean,
    variant: PropertyFieldVariant = PropertyFieldVariant.METADATA_ROW,
    onChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val clamped = percent?.coerceIn(0, 100)
    var open by remember { mutableStateOf(false) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val fillColor = when {
        clamped == 100 -> Color(0xFF16A34A)
        else -> MaterialTheme.colorScheme.primary
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(
                    when {
                        open -> MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
                        hovered && editable -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
                        else -> Color.Transparent
                    },
                )
                .hoverable(interaction)
                .clickable(enabled = editable, role = Role.Button) { open = true }
                .padding(
                    start = if (variant == PropertyFieldVariant.TABLE_CELL) 2.dp else 0.dp,
                    end = 4.dp,
                    top = if (variant == PropertyFieldVariant.TABLE_CELL) 4.dp else 5.dp,
                    bottom = if (variant == PropertyFieldVariant.TABLE_CELL) 4.dp else 5.dp,
                )
                .testTag("property-progress-trigger"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (clamped == null) {
                Text(
                    text = if (variant == PropertyFieldVariant.TABLE_CELL || !editable) {
                        "—"
                    } else {
                        stringResource(Res.string.property_progress_placeholder)
                    },
                    style = if (variant == PropertyFieldVariant.TABLE_CELL) {
                        MaterialTheme.typography.bodySmall
                    } else {
                        MaterialTheme.typography.bodyMedium
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(if (variant == PropertyFieldVariant.TABLE_CELL) 6.dp else 7.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                ) {
                    if (clamped > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(clamped / 100f)
                                .clip(CircleShape)
                                .background(fillColor),
                        )
                    }
                }
                Text(
                    text = "$clamped%",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    color = if (clamped == 100) fillColor else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        if (open) {
            var sliderValue by remember(open, clamped) { mutableStateOf((clamped ?: 0).toFloat()) }
            var textDraft by remember(open, clamped) { mutableStateOf((clamped ?: 0).toString()) }

            TagloomDropdownMenu(
                expanded = true,
                onDismissRequest = { open = false },
                modifier = Modifier.width(288.dp),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp).testTag("property-progress-popover"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(Res.string.property_progress_title),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            text = "${sliderValue.roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum",
                            ),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }

                    Slider(
                        value = sliderValue,
                        onValueChange = { next ->
                            sliderValue = next
                            textDraft = next.roundToInt().toString()
                        },
                        onValueChangeFinished = {
                            onChange(sliderValue.roundToInt().coerceIn(0, 100))
                        },
                        valueRange = 0f..100f,
                        modifier = Modifier.fillMaxWidth().testTag("property-progress-slider"),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            modifier = Modifier.width(82.dp).height(34.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                BasicTextField(
                                    value = textDraft,
                                    onValueChange = { incoming ->
                                        val filtered = incoming.filter(Char::isDigit).take(3)
                                        textDraft = filtered
                                        filtered.toIntOrNull()?.coerceIn(0, 100)?.let { valid ->
                                            sliderValue = valid.toFloat()
                                            onChange(valid)
                                        }
                                    },
                                    modifier = Modifier.weight(1f).testTag("property-progress-input"),
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                )
                                Text(
                                    text = "%",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        if (clamped != null) {
                            TextButton(
                                onClick = {
                                    onChange(null)
                                    open = false
                                },
                                modifier = Modifier.testTag("property-progress-clear"),
                            ) {
                                Text(stringResource(Res.string.editor_action_clear))
                            }
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PROGRESS_PRESETS.forEach { preset ->
                            val selected = sliderValue.roundToInt() == preset && clamped != null
                            Surface(
                                modifier = Modifier
                                    .clickable {
                                        sliderValue = preset.toFloat()
                                        textDraft = preset.toString()
                                        onChange(preset)
                                    }
                                    .testTag("property-progress-preset-$preset"),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                shape = RoundedCornerShape(6.dp),
                                border = if (selected) {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                } else {
                                    null
                                },
                            ) {
                                Text(
                                    text = "$preset%",
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 格式化数值步进结果，整数值省略 `.0` 后缀以保持整洁。
 *
 * @param value 计算后的双精度数。
 * @return 适合写回属性草稿的文本。
 */
private fun formatNumberStepValue(value: Double): String {
    val asLong = value.toLong()
    return if (value == asLong.toDouble()) asLong.toString() else value.toString()
}

/** 进度条弹层提供的快捷百分比档位。 */
private val PROGRESS_PRESETS: List<Int> = listOf(0, 25, 50, 75, 100)

/** 轻量邮箱格式提示正则，仅用于展示非阻塞格式校验提示。 */
private val EMAIL_PATTERN = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")

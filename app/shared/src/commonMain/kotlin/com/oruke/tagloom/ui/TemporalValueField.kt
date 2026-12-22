package com.oruke.tagloom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oruke.tagloom.time.TemporalCalendarMath
import com.oruke.tagloom.time.TemporalFieldSegment
import com.oruke.tagloom.time.TemporalInputError
import com.oruke.tagloom.time.TemporalInputException
import com.oruke.tagloom.time.TemporalKind
import com.oruke.tagloom.time.TemporalSegmentDraft
import com.oruke.tagloom.time.TemporalSegmentEngine
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 统一 H5 原生风格分段式日期 / 日期时间 / 时间控件（对标 `<input type="date" / "datetime-local" / "time">`）。
 *
 * - **左侧分段输入区**：没有自由文本竖线光标，年/月/日/时/分/上下午均为独立可选中整块高亮的分段，
 *   分隔符固定不可误删；支持直接敲数字实时校验并自动跳段、大小月与闰年自动重算钳位、`↑ / ↓` 循环步进、
 *   `← / → / Tab` 与 `/` `-` `:` 切段、`Backspace / Delete` 单段清空、`Ctrl+V` 粘贴解析与 `Esc` 撤销。
 * - **右侧图标按钮**：日历 / 时钟图标始终可见，仅点击该图标才展开纯可视化月历 / 时分选择器弹层。
 * - **精度保护**：仅切换显示偏好或未改动直接离开焦点时绝不重写笔记值，完整保留原始秒与毫秒精度。
 *
 * @param value 原始协议值（`YYYY-MM-DD` / ISO-8601 Instant / `HH:mm`），空文本表示未填写。
 * @param kind 时间字段类别（纯日期、日期时间、纯时间）。
 * @param editable 当前是否允许编辑。
 * @param onCommit 确认后的标准协议值，空文本表示清除。
 * @param variant 容器密度变体（属性行、表格单元格或默认值配置）。
 * @param modifier 外部布局与自动化测试修饰符。
 */
@Composable
internal fun TemporalValueField(
    value: String,
    kind: TemporalKind,
    editable: Boolean,
    onCommit: (String) -> Unit,
    variant: PropertyFieldVariant = PropertyFieldVariant.METADATA_ROW,
    modifier: Modifier = Modifier,
) {
    val controller = currentDateTimeSettings()
    val preferences = controller.preferences
    val system = controller.system
    val platform = controller.environment.platform
    val focusManager = LocalFocusManager.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    val dateOrder = remember(preferences, system) {
        TemporalCalendarMath.resolveDateSegmentOrder(preferences, system)
    }
    val dateSeparator = remember(preferences, system) {
        TemporalCalendarMath.resolveDateSeparator(preferences, system)
    }
    val twelveHourCycle = remember(preferences, system) {
        TemporalCalendarMath.isTwelveHourCycle(preferences, system)
    }
    val segments = remember(kind, dateOrder, twelveHourCycle) {
        TemporalSegmentEngine.segmentsFor(kind, dateOrder, twelveHourCycle)
    }
    val syncedDraft = remember(value, kind, preferences, system) {
        val parts = platform.decomposeTemporal(value, kind, preferences, system)
        TemporalSegmentEngine.fromParts(parts, kind)
    }

    var draft by remember(value, kind, preferences, system) { mutableStateOf(syncedDraft) }
    var activeSegment by remember(kind, dateOrder, twelveHourCycle) { mutableStateOf(segments.first()) }
    var focused by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var error by remember(value, kind, preferences, system) { mutableStateOf<TemporalInputError?>(null) }

    val focusRequester = remember { FocusRequester() }
    val rowInteraction = remember { MutableInteractionSource() }
    val rowHovered by rowInteraction.collectIsHoveredAsState()
    val iconInteraction = remember { MutableInteractionSource() }
    val iconHovered by iconInteraction.collectIsHoveredAsState()

    val amLabel = stringResource(Res.string.datetime_am)
    val pmLabel = stringResource(Res.string.datetime_pm)
    val iconRes = if (kind == TemporalKind.TIME) Res.drawable.ic_clock else Res.drawable.ic_calendar
    val pickerDescription = stringResource(
        when (kind) {
            TemporalKind.DATE -> Res.string.datetime_placeholder_date
            TemporalKind.DATETIME -> Res.string.datetime_placeholder_datetime
            TemporalKind.TIME -> Res.string.datetime_placeholder_time
        },
    )
    val textStyle = if (variant == PropertyFieldVariant.TABLE_CELL) {
        MaterialTheme.typography.bodySmall
    } else {
        MaterialTheme.typography.bodyMedium
    }

    // 外部值或本地化偏好变化且当前未处于未提交脏状态时同步分段展示，避免显示偏好变化触发写入。
    LaunchedEffect(syncedDraft) {
        if (!draft.dirty) {
            draft = syncedDraft
            error = null
        }
    }

    /**
     * 尝试把已完成的分段草稿合成为标准协议值并提交；若未改动则直接跳过以保留原始亚分钟精度。
     *
     * @param candidate 待检查草稿。
     * @param allowPartialEmpty 是否允许仅在全部清空时提交空串；未填全时保持当前草稿供用户继续补齐。
     */
    fun tryCommitDraft(candidate: TemporalSegmentDraft, allowPartialEmpty: Boolean) {
        if (!candidate.dirty) {
            error = null
            return
        }
        if (TemporalSegmentEngine.isEmpty(candidate, kind, twelveHourCycle)) {
            error = null
            draft = TemporalSegmentDraft()
            if (value.isNotBlank()) onCommit("")
            return
        }
        val completeParts = TemporalSegmentEngine.toCompleteParts(candidate, kind, twelveHourCycle)
        if (completeParts == null) {
            if (!allowPartialEmpty) {
                error = TemporalInputError.INVALID
            }
            return
        }
        try {
            val canonical = platform.composeTemporal(completeParts, kind, preferences, system)
            error = null
            draft = candidate.copy(typingBuffer = "", dirty = false)
            if (canonical != value) {
                onCommit(canonical)
            }
        } catch (failure: TemporalInputException) {
            error = failure.reason
        } catch (_: IllegalArgumentException) {
            error = TemporalInputError.INVALID
        }
    }

    /**
     * 切换激活分段前先落位当前分段未敲满的数字缓冲。
     *
     * @param target 目标激活分段。
     */
    fun switchSegment(target: TemporalFieldSegment) {
        val nowYear = platform.currentCivilParts(preferences, system).year
        val settled = TemporalSegmentEngine.commitPendingBuffer(draft, activeSegment, twelveHourCycle, nowYear)
        draft = settled
        activeSegment = target
        if (settled.dirty && settled.typingBuffer.isEmpty()) {
            tryCommitDraft(settled, allowPartialEmpty = true)
        }
    }

    /**
     * 按偏移量在分段之间左右切换。
     *
     * @param delta `-1` 向左，`+1` 向右。
     * @return 是否成功在控件内部消费了导航（已在边界返回 false 供 Tab 跳出）。
     */
    fun moveSegmentBy(delta: Int): Boolean {
        val currentIndex = segments.indexOf(activeSegment).coerceAtLeast(0)
        val targetIndex = currentIndex + delta
        if (targetIndex !in segments.indices) return false
        switchSegment(segments[targetIndex])
        return true
    }

    val kindTag = kind.name.lowercase()
    val hasAnyValue = !TemporalSegmentEngine.isEmpty(draft, kind, twelveHourCycle)
    val accessibleSummary = remember(draft, kind, dateOrder, dateSeparator, twelveHourCycle, amLabel, pmLabel) {
        buildSegmentedSummaryText(segments, draft, dateSeparator, twelveHourCycle, amLabel, pmLabel)
    }
    val compactSnug = variant == PropertyFieldVariant.METADATA_ROW

    Box(modifier = modifier.then(if (compactSnug) Modifier else Modifier.fillMaxWidth())) {
        Column(modifier = if (compactSnug) Modifier else Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .then(if (compactSnug) Modifier else Modifier.fillMaxWidth())
                    .clip(RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius))
                    .background(
                        when {
                            focused || pickerOpen -> MaterialTheme.colorScheme.surface
                            rowHovered && editable -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f)
                            else -> Color.Transparent
                        },
                    )
                    .border(
                        width = if (focused || pickerOpen || error != null) 1.dp else 0.dp,
                        color = when {
                            error != null -> MaterialTheme.colorScheme.error
                            focused || pickerOpen -> MaterialTheme.colorScheme.primary.copy(alpha = 0.78f)
                            else -> Color.Transparent
                        },
                        shape = RoundedCornerShape(TagloomSurfaceTokens.ControlCornerRadius),
                    )
                    .hoverable(rowInteraction)
                    .focusRequester(focusRequester)
                    .onFocusChanged { focusState ->
                        val wasFocused = focused
                        focused = focusState.isFocused
                        if (wasFocused && !focusState.isFocused && editable && !pickerOpen) {
                            val nowYear = platform.currentCivilParts(preferences, system).year
                            val settled = TemporalSegmentEngine.commitPendingBuffer(draft, activeSegment, twelveHourCycle, nowYear)
                            draft = settled
                            if (settled.dirty) {
                                tryCommitDraft(settled, allowPartialEmpty = false)
                            }
                        }
                    }
                    .then(if (editable) Modifier.focusable() else Modifier)
                    .onPreviewKeyEvent { event ->
                        if (!editable || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val nowParts = platform.currentCivilParts(preferences, system)
                        val ctrlOrMeta = event.isCtrlPressed || event.isMetaPressed
                        val digitChar = event.resolveDigitChar()
                        val separatorPressed = event.isSeparatorKey()

                        when {
                            // Ctrl/Cmd + V：直接粘贴本地化或 ISO 日期时间字符串并自动拆入各分段
                            ctrlOrMeta && event.key == Key.V -> {
                                val pasted = clipboard.getText()?.text?.trim().orEmpty()
                                if (pasted.isNotEmpty()) {
                                    runCatching { platform.parseTemporal(pasted, kind, preferences, system) }
                                        .onSuccess { canonical ->
                                            val parts = platform.decomposeTemporal(canonical, kind, preferences, system)
                                            draft = TemporalSegmentEngine.fromParts(parts, kind)
                                            error = null
                                            if (canonical != value) onCommit(canonical)
                                        }
                                        .onFailure { failure ->
                                            error = (failure as? TemporalInputException)?.reason ?: TemporalInputError.INVALID
                                        }
                                }
                                true
                            }

                            // Ctrl/Cmd + C：复制当前格式化日期时间
                            ctrlOrMeta && event.key == Key.C -> {
                                val toCopy = if (value.isNotBlank()) controller.format(value, kind) else accessibleSummary
                                clipboard.setText(AnnotatedString(toCopy))
                                true
                            }

                            digitChar != null -> {
                                val transition = TemporalSegmentEngine.handleDigit(
                                    draft = draft,
                                    activeSegment = activeSegment,
                                    segments = segments,
                                    digit = digitChar,
                                    twelveHourCycle = twelveHourCycle,
                                    fallbackYear = nowParts.year,
                                )
                                draft = transition.draft
                                activeSegment = transition.nextActiveSegment
                                error = null
                                if (transition.shouldCommit) {
                                    tryCommitDraft(transition.draft, allowPartialEmpty = true)
                                }
                                true
                            }

                            separatorPressed -> {
                                val transition = TemporalSegmentEngine.handleSeparator(
                                    draft = draft,
                                    activeSegment = activeSegment,
                                    segments = segments,
                                    twelveHourCycle = twelveHourCycle,
                                    fallbackYear = nowParts.year,
                                )
                                draft = transition.draft
                                activeSegment = transition.nextActiveSegment
                                if (transition.shouldCommit) {
                                    tryCommitDraft(transition.draft, allowPartialEmpty = true)
                                }
                                true
                            }

                            event.key == Key.DirectionLeft -> {
                                moveSegmentBy(-1)
                                true
                            }

                            event.key == Key.DirectionRight -> {
                                moveSegmentBy(1)
                                true
                            }

                            event.key == Key.Tab -> {
                                moveSegmentBy(if (event.isShiftPressed) -1 else 1)
                            }

                            event.key == Key.DirectionUp -> {
                                val transition = TemporalSegmentEngine.handleStep(
                                    draft = draft,
                                    activeSegment = activeSegment,
                                    step = 1,
                                    twelveHourCycle = twelveHourCycle,
                                    nowParts = nowParts,
                                )
                                draft = transition.draft
                                error = null
                                tryCommitDraft(transition.draft, allowPartialEmpty = true)
                                true
                            }

                            event.key == Key.DirectionDown -> {
                                val transition = TemporalSegmentEngine.handleStep(
                                    draft = draft,
                                    activeSegment = activeSegment,
                                    step = -1,
                                    twelveHourCycle = twelveHourCycle,
                                    nowParts = nowParts,
                                )
                                draft = transition.draft
                                error = null
                                tryCommitDraft(transition.draft, allowPartialEmpty = true)
                                true
                            }

                            activeSegment == TemporalFieldSegment.MERIDIEM && event.key == Key.Spacebar -> {
                                val transition = TemporalSegmentEngine.handleStep(
                                    draft = draft,
                                    activeSegment = TemporalFieldSegment.MERIDIEM,
                                    step = 1,
                                    twelveHourCycle = true,
                                    nowParts = nowParts,
                                )
                                draft = transition.draft
                                error = null
                                tryCommitDraft(transition.draft, allowPartialEmpty = true)
                                true
                            }

                            activeSegment == TemporalFieldSegment.MERIDIEM &&
                                (event.key == Key.A || event.utf16CodePoint == 'a'.code || event.utf16CodePoint == 'A'.code) -> {
                                val transition = TemporalSegmentEngine.handleMeridiemSelect(draft, isPm = false)
                                draft = transition.draft
                                error = null
                                tryCommitDraft(transition.draft, allowPartialEmpty = true)
                                true
                            }

                            activeSegment == TemporalFieldSegment.MERIDIEM &&
                                (event.key == Key.P || event.utf16CodePoint == 'p'.code || event.utf16CodePoint == 'P'.code) -> {
                                val transition = TemporalSegmentEngine.handleMeridiemSelect(draft, isPm = true)
                                draft = transition.draft
                                error = null
                                tryCommitDraft(transition.draft, allowPartialEmpty = true)
                                true
                            }

                            event.key == Key.Backspace || event.key == Key.Delete -> {
                                val transition = TemporalSegmentEngine.handleClearSegment(
                                    draft = draft,
                                    activeSegment = activeSegment,
                                    twelveHourCycle = twelveHourCycle,
                                )
                                draft = transition.draft
                                error = null
                                tryCommitDraft(transition.draft, allowPartialEmpty = true)
                                true
                            }

                            event.key == Key.Enter || event.key == Key.NumPadEnter -> {
                                val settled = TemporalSegmentEngine.commitPendingBuffer(draft, activeSegment, twelveHourCycle, nowParts.year)
                                draft = settled
                                tryCommitDraft(settled, allowPartialEmpty = false)
                                if (error == null) focusManager.clearFocus()
                                true
                            }

                            event.key == Key.Escape -> {
                                draft = syncedDraft
                                error = null
                                focusManager.clearFocus()
                                true
                            }

                            else -> false
                        }
                    }
                    .padding(
                        start = if (focused || pickerOpen || variant == PropertyFieldVariant.TABLE_CELL) 4.dp else 0.dp,
                        end = 2.dp,
                        top = if (variant == PropertyFieldVariant.TABLE_CELL) 2.dp else 2.5.dp,
                        bottom = if (variant == PropertyFieldVariant.TABLE_CELL) 2.dp else 2.5.dp,
                    )
                    .semantics { contentDescription = accessibleSummary }
                    .testTag("temporal-field-$kindTag"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compactSnug) 4.dp else 1.dp),
            ) {
                // 左侧行内分段区（METADATA_ROW 模式下紧凑包裹避免日历图标飘到右侧相邻列；表格与表单模式下占满剩余宽度）
                Row(
                    modifier = Modifier
                        .then(if (compactSnug) Modifier else Modifier.weight(1f))
                        .tagloomHandPointer(editable)
                        .clickable(
                            enabled = editable,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            focusRequester.requestFocus()
                        },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val dateSegments = segments.filter {
                        it == TemporalFieldSegment.YEAR || it == TemporalFieldSegment.MONTH || it == TemporalFieldSegment.DAY
                    }
                    val timeSegments = segments.filter {
                        it == TemporalFieldSegment.HOUR || it == TemporalFieldSegment.MINUTE || it == TemporalFieldSegment.MERIDIEM
                    }

                    dateSegments.forEachIndexed { index, segment ->
                        if (index > 0) {
                            TemporalSeparatorGlyph(dateSeparator, textStyle)
                        }
                        val (label, isPlaceholder) = TemporalSegmentEngine.segmentDisplay(
                            segment = segment,
                            draft = draft,
                            activeSegment = if (focused) activeSegment else null,
                            twelveHourCycle = twelveHourCycle,
                            amLabel = amLabel,
                            pmLabel = pmLabel,
                        )
                        InlineTemporalSegmentPill(
                            label = label,
                            isPlaceholder = isPlaceholder,
                            highlighted = editable && focused && activeSegment == segment,
                            editable = editable,
                            textStyle = textStyle,
                            tag = "temporal-seg-$kindTag-${segment.name.lowercase()}",
                            onClick = {
                                if (focused && activeSegment != segment) {
                                    switchSegment(segment)
                                } else {
                                    activeSegment = segment
                                }
                                focusRequester.requestFocus()
                            },
                        )
                    }

                    if (dateSegments.isNotEmpty() && timeSegments.isNotEmpty()) {
                        Spacer(Modifier.size(6.dp))
                    }

                    timeSegments.forEachIndexed { index, segment ->
                        if (index > 0 && segment == TemporalFieldSegment.MINUTE) {
                            TemporalSeparatorGlyph(":", textStyle)
                        } else if (segment == TemporalFieldSegment.MERIDIEM) {
                            Spacer(Modifier.size(4.dp))
                        }
                        val (label, isPlaceholder) = TemporalSegmentEngine.segmentDisplay(
                            segment = segment,
                            draft = draft,
                            activeSegment = if (focused) activeSegment else null,
                            twelveHourCycle = twelveHourCycle,
                            amLabel = amLabel,
                            pmLabel = pmLabel,
                        )
                        InlineTemporalSegmentPill(
                            label = label,
                            isPlaceholder = isPlaceholder,
                            highlighted = editable && focused && activeSegment == segment,
                            editable = editable,
                            textStyle = textStyle,
                            tag = "temporal-seg-$kindTag-${segment.name.lowercase()}",
                            onClick = {
                                if (segment == TemporalFieldSegment.MERIDIEM && focused && activeSegment == TemporalFieldSegment.MERIDIEM) {
                                    val nowParts = platform.currentCivilParts(preferences, system)
                                    val transition = TemporalSegmentEngine.handleStep(
                                        draft = draft,
                                        activeSegment = TemporalFieldSegment.MERIDIEM,
                                        step = 1,
                                        twelveHourCycle = true,
                                        nowParts = nowParts,
                                    )
                                    draft = transition.draft
                                    error = null
                                    tryCommitDraft(transition.draft, allowPartialEmpty = true)
                                } else {
                                    if (focused && activeSegment != segment) {
                                        switchSegment(segment)
                                    } else {
                                        activeSegment = segment
                                    }
                                    focusRequester.requestFocus()
                                }
                            },
                        )
                    }
                }

                // 右侧独立日历 / 时钟图标按钮：保持固定坐标不被悬停清空按钮顶跑（零布局抖动），仅点击此图标呼出纯可视化选择器
                if (editable) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(
                                when {
                                    pickerOpen -> MaterialTheme.colorScheme.primaryContainer
                                    iconHovered -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    else -> Color.Transparent
                                },
                            )
                            .hoverable(iconInteraction)
                            .tagloomHandPointer()
                            .clickable(role = Role.Button) {
                                error = null
                                pickerOpen = true
                            }
                            .semantics { contentDescription = pickerDescription }
                            .testTag("temporal-picker-trigger-$kindTag"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(iconRes),
                            contentDescription = pickerDescription,
                            modifier = Modifier.size(14.dp),
                            tint = if (pickerOpen || iconHovered) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }

                // 悬停或聚焦且存在已填分段时，在日历/时钟图标右侧浮现一键清空 × 按钮，确保左侧图标坐标纹丝不动
                if (editable && hasAnyValue && (rowHovered || focused) && variant != PropertyFieldVariant.TABLE_CELL) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .tagloomHandPointer()
                            .clickable(role = Role.Button) {
                                draft = TemporalSegmentDraft()
                                error = null
                                if (value.isNotBlank()) onCommit("")
                            }
                            .testTag("temporal-inline-clear-$kindTag"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_close),
                            contentDescription = stringResource(Res.string.editor_action_clear),
                            modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            error?.let { reason ->
                if (variant != PropertyFieldVariant.TABLE_CELL) {
                    Text(
                        text = stringResource(
                            when (reason) {
                                TemporalInputError.INVALID -> Res.string.datetime_invalid
                                TemporalInputError.NONEXISTENT -> Res.string.datetime_nonexistent
                                TemporalInputError.AMBIGUOUS -> Res.string.datetime_ambiguous
                            },
                        ),
                        modifier = Modifier.padding(top = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        if (pickerOpen) {
            TemporalPickerPopover(
                original = value,
                kind = kind,
                controller = controller,
                onDismiss = { pickerOpen = false },
                onCommit = { canonical ->
                    val parts = platform.decomposeTemporal(canonical, kind, preferences, system)
                    draft = TemporalSegmentEngine.fromParts(parts, kind)
                    error = null
                    onCommit(canonical)
                },
            )
        }
    }
}

/**
 * 渲染行内单个可整块高亮选中的日期/时间分段（仿浏览器原生 H5 spinbutton 选区样式）。
 *
 * @param label 分段展示字符（如 `2026`、`09`、`mm`、`上午`）。
 * @param isPlaceholder 是否为空占位符状态。
 * @param highlighted 是否为当前键盘激活的高亮分段。
 * @param editable 是否允许点击选中。
 * @param textStyle 跟随容器变体的字体样式。
 * @param tag 自动化测试标签。
 * @param onClick 点击选中该分段。
 */
@Composable
private fun InlineTemporalSegmentPill(
    label: String,
    isPlaceholder: Boolean,
    highlighted: Boolean,
    editable: Boolean,
    textStyle: androidx.compose.ui.text.TextStyle,
    tag: String,
    onClick: () -> Unit,
) {
    Text(
        text = label,
        modifier = Modifier
            .testTag(tag)
            .clip(RoundedCornerShape(3.dp))
            .background(if (highlighted) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(
                enabled = editable,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 2.dp, vertical = 1.dp),
        style = textStyle.copy(
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Normal,
            fontFeatureSettings = "tnum",
        ),
        color = when {
            highlighted -> MaterialTheme.colorScheme.onPrimary
            isPlaceholder -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
            else -> MaterialTheme.colorScheme.onSurface
        },
        maxLines = 1,
    )
}

/**
 * 渲染不可被删除的固定分段分隔符（`/`、`-`、`.` 或 `:`）。
 *
 * @param symbol 分隔符字符。
 * @param textStyle 跟随容器变体的字体样式。
 */
@Composable
private fun TemporalSeparatorGlyph(
    symbol: String,
    textStyle: androidx.compose.ui.text.TextStyle,
) {
    Text(
        text = symbol,
        modifier = Modifier.padding(horizontal = 2.dp),
        style = textStyle,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
        maxLines = 1,
    )
}

/**
 * 将当前分段草稿拼接为可读摘要文本，供无障碍语义与 `Ctrl+C` 复制使用。
 *
 * @param segments 当前分段顺序。
 * @param draft 当前草稿。
 * @param dateSeparator 日期分隔符。
 * @param twelveHourCycle 是否 12 小时制。
 * @param amLabel 上午文案。
 * @param pmLabel 下午文案。
 * @return 拼接后的完整日期时间文本。
 */
private fun buildSegmentedSummaryText(
    segments: List<TemporalFieldSegment>,
    draft: TemporalSegmentDraft,
    dateSeparator: String,
    twelveHourCycle: Boolean,
    amLabel: String,
    pmLabel: String,
): String {
    val datePart = segments
        .filter { it == TemporalFieldSegment.YEAR || it == TemporalFieldSegment.MONTH || it == TemporalFieldSegment.DAY }
        .joinToString(dateSeparator) { seg ->
            TemporalSegmentEngine.segmentDisplay(seg, draft, null, twelveHourCycle, amLabel, pmLabel).first
        }
    val hasTime = segments.any { it == TemporalFieldSegment.HOUR }
    val timePart = if (hasTime) {
        val hh = TemporalSegmentEngine.segmentDisplay(TemporalFieldSegment.HOUR, draft, null, twelveHourCycle, amLabel, pmLabel).first
        val mm = TemporalSegmentEngine.segmentDisplay(TemporalFieldSegment.MINUTE, draft, null, twelveHourCycle, amLabel, pmLabel).first
        if (twelveHourCycle) {
            val meridiem = TemporalSegmentEngine.segmentDisplay(TemporalFieldSegment.MERIDIEM, draft, null, true, amLabel, pmLabel).first
            "$hh:$mm $meridiem"
        } else {
            "$hh:$mm"
        }
    } else {
        ""
    }
    return listOf(datePart, timePart).filter(String::isNotEmpty).joinToString(" ")
}

/**
 * 从键盘事件中解析主键盘、小键盘或 Unicode 码点对应的数字字符（`'0'..'9'`）。
 *
 * @return 对应数字字符；非数字键返回 null。
 */
private fun KeyEvent.resolveDigitChar(): Char? {
    val byKey = when (key) {
        Key.Zero, Key.NumPad0 -> '0'
        Key.One, Key.NumPad1 -> '1'
        Key.Two, Key.NumPad2 -> '2'
        Key.Three, Key.NumPad3 -> '3'
        Key.Four, Key.NumPad4 -> '4'
        Key.Five, Key.NumPad5 -> '5'
        Key.Six, Key.NumPad6 -> '6'
        Key.Seven, Key.NumPad7 -> '7'
        Key.Eight, Key.NumPad8 -> '8'
        Key.Nine, Key.NumPad9 -> '9'
        else -> null
    }
    if (byKey != null) return byKey
    val code = utf16CodePoint
    return if (code in '0'.code..'9'.code) code.toChar() else null
}

/**
 * 判断键盘事件是否为日期/时间分段分隔符键（`/`、`-`、`.`、`:` 或中文全角冒号）。
 *
 * @return 属于分段分隔符键时返回 `true`。
 */
private fun KeyEvent.isSeparatorKey(): Boolean = key in setOf(
    Key.Slash,
    Key.NumPadDivide,
    Key.Minus,
    Key.NumPadSubtract,
    Key.Period,
    Key.NumPadDot,
) || utf16CodePoint in setOf('/'.code, '-'.code, '.'.code, ':'.code, '：'.code)

/**
 * 兼容旧版 `dateOnly` 布尔签名的重载，转发至 [TemporalKind] 统一实现。
 *
 * @param value 原始协议值，空文本表示尚未填写。
 * @param dateOnly 是否为不做时区转换的纯日期。
 * @param editable 是否允许编辑。
 * @param onCommit 确认后的标准 ISO 值，空文本表示清除。
 * @param modifier 外部尺寸和自动化语义。
 */
@Composable
internal fun TemporalValueField(
    value: String,
    dateOnly: Boolean,
    editable: Boolean,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    TemporalValueField(
        value = value,
        kind = if (dateOnly) TemporalKind.DATE else TemporalKind.DATETIME,
        editable = editable,
        onCommit = onCommit,
        variant = PropertyFieldVariant.METADATA_ROW,
        modifier = modifier,
    )
}

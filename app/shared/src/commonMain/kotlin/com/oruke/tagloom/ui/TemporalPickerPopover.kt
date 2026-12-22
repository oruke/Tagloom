package com.oruke.tagloom.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.oruke.tagloom.time.CivilDateTimeParts
import com.oruke.tagloom.time.TemporalCalendarMath
import com.oruke.tagloom.time.TemporalInputError
import com.oruke.tagloom.time.TemporalInputException
import com.oruke.tagloom.time.TemporalKind
import org.jetbrains.compose.resources.stringResource
import tagloom.app.shared.generated.resources.*

/**
 * 纯可视化日期 / 日期时间 / 时间弹层选择器（仅由右侧日历/时钟图标触发）。
 *
 * 不在弹层内重复堆叠文本输入框，与 H5 原生日期/时间控件交互完全一致：
 * - `DATE`：点击日历任意一天或「今天」立即提交并关闭弹层；
 * - `TIME`：滚动点选时/分（自动适配 12/24 小时制）后点击「确定」或「此刻」提交；
 * - `DATETIME`：月历与时分双列并排选择，顶部展示实时预览与当前时区徽章，并执行夏令时严格校验。
 *
 * @param original 当前权威协议值；空文本表示未填写。
 * @param kind 时间字段类别。
 * @param controller 当前日期时间显示偏好控制器。
 * @param onDismiss 关闭选择器。
 * @param onCommit 确认后的标准协议值；空文本表示清除。
 */
@Composable
internal fun TemporalPickerPopover(
    original: String,
    kind: TemporalKind,
    controller: DateTimeSettingsController,
    onDismiss: () -> Unit,
    onCommit: (String) -> Unit,
) {
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val compact = windowWidth < 720.dp
    if (compact) {
        Dialog(onDismissRequest = onDismiss) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    tonalElevation = 0.dp,
                    shadowElevation = 10.dp,
                ) {
                    TemporalPickerContent(
                        original = original,
                        kind = kind,
                        controller = controller,
                        compact = true,
                        onDismiss = onDismiss,
                        onCommit = onCommit,
                    )
                }
            }
        }
    } else {
        val popoverWidth = when (kind) {
            TemporalKind.DATE -> 304.dp
            TemporalKind.TIME -> 268.dp
            TemporalKind.DATETIME -> 456.dp
        }
        TagloomDropdownMenu(
            expanded = true,
            onDismissRequest = onDismiss,
            modifier = Modifier.width(popoverWidth),
        ) {
            TemporalPickerContent(
                original = original,
                kind = kind,
                controller = controller,
                compact = false,
                onDismiss = onDismiss,
                onCommit = onCommit,
            )
        }
    }
}

/**
 * 渲染纯可视化日历与时分选择面板主体。
 *
 * @param original 当前权威协议值。
 * @param kind 时间字段类别。
 * @param controller 当前日期时间显示偏好控制器。
 * @param compact 是否使用窄屏堆叠布局。
 * @param onDismiss 关闭弹层。
 * @param onCommit 提交标准协议值。
 */
@Composable
private fun TemporalPickerContent(
    original: String,
    kind: TemporalKind,
    controller: DateTimeSettingsController,
    compact: Boolean,
    onDismiss: () -> Unit,
    onCommit: (String) -> Unit,
) {
    val preferences = remember { controller.preferences }
    val system = remember { controller.system }
    val platform = controller.environment.platform
    val todayParts = remember { platform.currentCivilParts(preferences, system) }
    val initialParts = remember { platform.decomposeTemporal(original, kind, preferences, system) ?: todayParts }
    val twelveHourCycle = remember { TemporalCalendarMath.isTwelveHourCycle(preferences, system) }

    var parts by remember { mutableStateOf(initialParts) }
    var viewYear by remember { mutableStateOf(initialParts.year) }
    var viewMonth by remember { mutableStateOf(initialParts.month) }
    var dirty by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<TemporalInputError?>(null) }

    /**
     * 将当前选中的公历分段合成为权威协议值并提交；若 `DATETIME` 命中夏令时缺口或歧义则留在弹层提示。
     *
     * @param targetParts 待提交的公历分段。
     */
    fun commitParts(targetParts: CivilDateTimeParts) {
        try {
            val canonical = platform.composeTemporal(targetParts, kind, preferences, system)
            onCommit(canonical)
            onDismiss()
        } catch (failure: TemporalInputException) {
            error = failure.reason
        } catch (_: IllegalArgumentException) {
            error = TemporalInputError.INVALID
        }
    }

    val previewFormatted = remember(parts, kind, preferences, system) {
        runCatching {
            val canonical = platform.composeTemporal(parts, kind, preferences, system)
            platform.formatTemporal(canonical, kind, preferences, system)
        }.getOrElse {
            when (kind) {
                TemporalKind.DATE -> TemporalCalendarMath.formatIsoDate(parts.year, parts.month, parts.day)
                TemporalKind.TIME -> TemporalCalendarMath.formatIsoTime(parts.hour, parts.minute)
                TemporalKind.DATETIME -> "${TemporalCalendarMath.formatIsoDate(parts.year, parts.month, parts.day)} ${TemporalCalendarMath.formatIsoTime(parts.hour, parts.minute)}"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(14.dp)
            .testTag("temporal-picker-popover"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 1. 顶部实时选择预览与时区徽章（DATE 直接以月历年月栏作为头部，保持极简）
        if (kind != TemporalKind.DATE) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = previewFormatted,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFeatureSettings = "tnum",
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (kind == TemporalKind.DATETIME) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(4.dp),
                    ) {
                        Text(
                            text = preferences.zoneId ?: system.zoneId,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        // 2. 纯可视化月历 / 时分双列主体
        when (kind) {
            TemporalKind.DATE -> CalendarMonthGrid(
                viewYear = viewYear,
                viewMonth = viewMonth,
                selectedParts = parts,
                hasSelection = original.isNotBlank() || dirty,
                todayParts = todayParts,
                onNavigateMonth = { nextYear, nextMonth ->
                    viewYear = nextYear
                    viewMonth = nextMonth
                },
                onSelectDate = { year, month, day ->
                    val next = parts.copy(year = year, month = month, day = day)
                    parts = next
                    dirty = true
                    // 纯日期遵循 H5 <input type="date"> 体验：点选日期即刻提交并关闭。
                    commitParts(next)
                },
            )

            TemporalKind.TIME -> TimeColumnPicker(
                selectedHour = parts.hour,
                selectedMinute = parts.minute,
                twelveHourCycle = twelveHourCycle,
                onSelectTime = { hour, minute ->
                    parts = parts.copy(hour = hour, minute = minute)
                    dirty = true
                    error = null
                },
                modifier = Modifier.fillMaxWidth(),
            )

            TemporalKind.DATETIME -> if (compact) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CalendarMonthGrid(
                        viewYear = viewYear,
                        viewMonth = viewMonth,
                        selectedParts = parts,
                        hasSelection = original.isNotBlank() || dirty,
                        todayParts = todayParts,
                        onNavigateMonth = { nextYear, nextMonth ->
                            viewYear = nextYear
                            viewMonth = nextMonth
                        },
                        onSelectDate = { year, month, day ->
                            parts = parts.copy(year = year, month = month, day = day)
                            viewYear = year
                            viewMonth = month
                            dirty = true
                            error = null
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    TimeColumnPicker(
                        selectedHour = parts.hour,
                        selectedMinute = parts.minute,
                        twelveHourCycle = twelveHourCycle,
                        onSelectTime = { hour, minute ->
                            parts = parts.copy(hour = hour, minute = minute)
                            dirty = true
                            error = null
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(Modifier.weight(1.65f)) {
                        CalendarMonthGrid(
                            viewYear = viewYear,
                            viewMonth = viewMonth,
                            selectedParts = parts,
                            hasSelection = original.isNotBlank() || dirty,
                            todayParts = todayParts,
                            onNavigateMonth = { nextYear, nextMonth ->
                                viewYear = nextYear
                                viewMonth = nextMonth
                            },
                            onSelectDate = { year, month, day ->
                                parts = parts.copy(year = year, month = month, day = day)
                                viewYear = year
                                viewMonth = month
                                dirty = true
                                error = null
                            },
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        TimeColumnPicker(
                            selectedHour = parts.hour,
                            selectedMinute = parts.minute,
                            twelveHourCycle = twelveHourCycle,
                            onSelectTime = { hour, minute ->
                                parts = parts.copy(hour = hour, minute = minute)
                                dirty = true
                                error = null
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        // 3. 夏令时等校验错误提示
        error?.let { reason ->
            Text(
                text = stringResource(
                    when (reason) {
                        TemporalInputError.INVALID -> Res.string.datetime_invalid
                        TemporalInputError.NONEXISTENT -> Res.string.datetime_nonexistent
                        TemporalInputError.AMBIGUOUS -> Res.string.datetime_ambiguous
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        // 4. 底部快捷动作栏（今天 / 此刻 / 清除 / 确定）
        val compactButtonPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextButton(
                onClick = {
                    val now = platform.currentCivilParts(preferences, system)
                    parts = now
                    viewYear = now.year
                    viewMonth = now.month
                    dirty = true
                    error = null
                    if (kind == TemporalKind.DATE) {
                        commitParts(now)
                    }
                },
                contentPadding = compactButtonPadding,
                modifier = Modifier.testTag("temporal-picker-now"),
            ) {
                Text(
                    text = stringResource(
                        if (kind == TemporalKind.DATE) Res.string.datetime_today else Res.string.datetime_now,
                    ),
                    maxLines = 1,
                    softWrap = false,
                )
            }
            if (original.isNotBlank()) {
                TextButton(
                    onClick = {
                        onCommit("")
                        onDismiss()
                    },
                    contentPadding = compactButtonPadding,
                    modifier = Modifier.testTag("temporal-picker-clear"),
                ) {
                    Text(
                        text = stringResource(Res.string.editor_action_clear),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (kind != TemporalKind.DATE) {
                Button(
                    onClick = {
                        if (!dirty && original.isNotBlank()) {
                            // 未改动时直接关闭，保留原始秒/毫秒精度且不产生无意义保存。
                            onDismiss()
                        } else {
                            commitParts(parts)
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("temporal-picker-confirm"),
                ) {
                    Text(
                        text = stringResource(Res.string.workspace_action_save),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/**
 * 纯 KMP 公历月历网格组件，支持上下月切换、点击年月快速跳月和当天/选中日高亮。
 *
 * @param viewYear 当前展示的年份。
 * @param viewMonth 当前展示的月份（1..12）。
 * @param selectedParts 当前选中的日期。
 * @param hasSelection 是否存在已选日期（空值打开时不把“今天”错误染为已选中态）。
 * @param todayParts 设备当前的“今天”日期。
 * @param onNavigateMonth 切换展示年月回调。
 * @param onSelectDate 点击某一天的回调。
 */
@Composable
private fun CalendarMonthGrid(
    viewYear: Int,
    viewMonth: Int,
    selectedParts: CivilDateTimeParts,
    hasSelection: Boolean,
    todayParts: CivilDateTimeParts,
    onNavigateMonth: (Int, Int) -> Unit,
    onSelectDate: (Int, Int, Int) -> Unit,
) {
    var pickingMonth by remember { mutableStateOf(false) }
    val weekdayLabels = listOf(
        stringResource(Res.string.datetime_weekday_mon),
        stringResource(Res.string.datetime_weekday_tue),
        stringResource(Res.string.datetime_weekday_wed),
        stringResource(Res.string.datetime_weekday_thu),
        stringResource(Res.string.datetime_weekday_fri),
        stringResource(Res.string.datetime_weekday_sat),
        stringResource(Res.string.datetime_weekday_sun),
    )

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "‹",
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        if (pickingMonth) {
                            onNavigateMonth((viewYear - 1).coerceAtLeast(1), viewMonth)
                        } else if (viewMonth == 1) {
                            onNavigateMonth((viewYear - 1).coerceAtLeast(1), 12)
                        } else {
                            onNavigateMonth(viewYear, viewMonth - 1)
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag("temporal-prev-month"),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (pickingMonth) "$viewYear" else stringResource(Res.string.datetime_year_month_header, viewYear, viewMonth),
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { pickingMonth = !pickingMonth }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("temporal-month-header"),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "›",
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        if (pickingMonth) {
                            onNavigateMonth((viewYear + 1).coerceAtMost(9999), viewMonth)
                        } else if (viewMonth == 12) {
                            onNavigateMonth((viewYear + 1).coerceAtMost(9999), 1)
                        } else {
                            onNavigateMonth(viewYear, viewMonth + 1)
                        }
                    }
                    .padding(horizontal = 10.dp, vertical = 4.dp)
                    .testTag("temporal-next-month"),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (pickingMonth) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..12).chunked(4).forEach { rowMonths ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowMonths.forEach { month ->
                            val isCurrent = month == viewMonth
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(
                                        if (isCurrent) MaterialTheme.colorScheme.primaryContainer
                                        else MaterialTheme.colorScheme.surfaceContainerLow,
                                    )
                                    .clickable {
                                        onNavigateMonth(viewYear, month)
                                        pickingMonth = false
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "${month}月",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth()) {
                weekdayLabels.forEach { dayName ->
                    Text(
                        text = dayName,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val cells = remember(viewYear, viewMonth) { buildCalendarCells(viewYear, viewMonth) }
            cells.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    week.forEach { cell ->
                        val isSelected = hasSelection &&
                            cell.year == selectedParts.year &&
                            cell.month == selectedParts.month &&
                            cell.day == selectedParts.day
                        val isToday = cell.year == todayParts.year &&
                            cell.month == todayParts.month &&
                            cell.day == todayParts.day
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(30.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                )
                                .then(
                                    if (isToday && !isSelected) {
                                        Modifier.border(1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { onSelectDate(cell.year, cell.month, cell.day) }
                                .testTag("temporal-day-${cell.year}-${cell.month}-${cell.day}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = cell.day.toString(),
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (isSelected || isToday) FontWeight.SemiBold else FontWeight.Normal,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = when {
                                    isSelected -> MaterialTheme.colorScheme.onPrimary
                                    cell.inCurrentMonth -> MaterialTheme.colorScheme.onSurface
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 渲染时/分双列滚动时间选择器，自动适配 12 小时制与 24 小时制。
 *
 * @param selectedHour 当前选中的 24 小时制小时（0..23）。
 * @param selectedMinute 当前选中的分钟（0..59）。
 * @param twelveHourCycle 是否使用 12 小时制。
 * @param onSelectTime 选择新小时和分钟的回调。
 * @param modifier 外部修饰符。
 */
@Composable
private fun TimeColumnPicker(
    selectedHour: Int,
    selectedMinute: Int,
    twelveHourCycle: Boolean,
    onSelectTime: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isPm = selectedHour >= 12
    val hours = remember(twelveHourCycle) {
        if (twelveHourCycle) listOf(12, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11) else (0..23).toList()
    }
    val minutes = remember { (0..59).toList() }
    val selectedDisplayHour = if (twelveHourCycle) {
        val mod = selectedHour % 12
        if (mod == 0) 12 else mod
    } else {
        selectedHour
    }
    val density = LocalDensity.current
    val hourScrollState = rememberScrollState()
    val minuteScrollState = rememberScrollState()
    // Material3 DropdownMenu 内部会触发 IntrinsicSize.Max 测量，不能嵌套 LazyColumn(SubcomposeLayout)，
    // 时/分数量固定为 24 与 60 项，直接使用常规 Column + verticalScroll 兼具流畅度与零 Subcompose 冲突。
    LaunchedEffect(selectedDisplayHour) {
        val index = hours.indexOf(selectedDisplayHour).coerceAtLeast(0)
        val itemPx = with(density) { 30.dp.roundToPx() }
        hourScrollState.scrollTo(((index - 2).coerceAtLeast(0)) * itemPx)
    }
    LaunchedEffect(selectedMinute) {
        val itemPx = with(density) { 30.dp.roundToPx() }
        minuteScrollState.scrollTo(((selectedMinute - 2).coerceAtLeast(0)) * itemPx)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (twelveHourCycle) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MeridiemPill(
                    label = stringResource(Res.string.datetime_am),
                    selected = !isPm,
                    modifier = Modifier.weight(1f).testTag("temporal-meridiem-am"),
                    onClick = { if (isPm) onSelectTime(selectedHour - 12, selectedMinute) },
                )
                MeridiemPill(
                    label = stringResource(Res.string.datetime_pm),
                    selected = isPm,
                    modifier = Modifier.weight(1f).testTag("temporal-meridiem-pm"),
                    onClick = { if (!isPm) onSelectTime(selectedHour + 12, selectedMinute) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(Res.string.datetime_hour_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(172.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .verticalScroll(hourScrollState)
                        .padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    hours.forEach { hour ->
                        val active = hour == selectedDisplayHour
                        TimeColumnCell(
                            text = hour.toString().padStart(2, '0'),
                            selected = active,
                            tag = "temporal-hour-${hour.toString().padStart(2, '0')}",
                            onClick = {
                                val hour24 = if (twelveHourCycle) {
                                    val base = hour % 12
                                    if (isPm) base + 12 else base
                                } else {
                                    hour
                                }
                                onSelectTime(hour24, selectedMinute)
                            },
                        )
                    }
                }
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(Res.string.datetime_minute_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(172.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .verticalScroll(minuteScrollState)
                        .padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    minutes.forEach { minute ->
                        val active = minute == selectedMinute
                        TimeColumnCell(
                            text = minute.toString().padStart(2, '0'),
                            selected = active,
                            tag = "temporal-minute-${minute.toString().padStart(2, '0')}",
                            onClick = { onSelectTime(selectedHour, minute) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 渲染上午/下午切换胶囊。
 *
 * @param label 文案。
 * @param selected 当前是否选中。
 * @param modifier 布局与测试修饰符。
 * @param onClick 点击切换。
 */
@Composable
private fun MeridiemPill(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(28.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceContainerLow,
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            ),
            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 渲染时/分列表中的单行选项。
 *
 * @param text 两位数字文本。
 * @param selected 是否当前选中。
 * @param tag 测试标签。
 * @param onClick 点击选择。
 */
@Composable
private fun TimeColumnCell(
    text: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(28.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else Color.Transparent)
            .clickable(onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                fontFeatureSettings = "tnum",
            ),
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** 日历网格中的单个日期单元。 */
private data class CalendarDayCell(
    /** 所属公历年份。 */
    val year: Int,
    /** 所属公历月份（1..12）。 */
    val month: Int,
    /** 当月第几天（1..31）。 */
    val day: Int,
    /** 是否属于当前正在展示的月份。 */
    val inCurrentMonth: Boolean,
)

/**
 * 生成 42 格（6 周 × 7 天，周一为每周第一天）的月历网格数据。
 *
 * @param year 目标年份。
 * @param month 目标月份（1..12）。
 * @return 包含上月尾日、当月全日和下月初日的 42 个日期单元。
 */
private fun buildCalendarCells(year: Int, month: Int): List<CalendarDayCell> {
    val firstWeekday = TemporalCalendarMath.dayOfWeekMondayFirst(year, month, 1)
    val leadingCount = firstWeekday
    val prevYear = if (month == 1) (year - 1).coerceAtLeast(1) else year
    val prevMonth = if (month == 1) 12 else month - 1
    val prevMonthDays = TemporalCalendarMath.daysInMonth(prevYear, prevMonth)
    val currentMonthDays = TemporalCalendarMath.daysInMonth(year, month)
    val nextYear = if (month == 12) (year + 1).coerceAtMost(9999) else year
    val nextMonth = if (month == 12) 1 else month + 1

    return buildList(42) {
        for (offset in leadingCount downTo 1) {
            add(CalendarDayCell(prevYear, prevMonth, prevMonthDays - offset + 1, inCurrentMonth = false))
        }
        for (day in 1..currentMonthDays) {
            add(CalendarDayCell(year, month, day, inCurrentMonth = true))
        }
        var nextDay = 1
        while (size < 42) {
            add(CalendarDayCell(nextYear, nextMonth, nextDay++, inCurrentMonth = false))
        }
    }
}

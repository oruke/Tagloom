package com.oruke.tagloom.time

/**
 * H5 风格行内分段日期/时间控件的独立编辑段。
 */
enum class TemporalFieldSegment {
    /** 四位公历年份（1..9999）。 */
    YEAR,

    /** 两位公历月份（01..12）。 */
    MONTH,

    /** 两位公历日期（01..当月最大天数）。 */
    DAY,

    /** 两位小时（24 小时制 00..23，12 小时制 01..12）。 */
    HOUR,

    /** 两位分钟（00..59）。 */
    MINUTE,

    /** 12 小时制上午/下午切换段。 */
    MERIDIEM,
}

/**
 * 承载行内 H5 分段日期/时间控件的全部可空分段草稿与键入缓冲状态。
 *
 * 与浏览器原生 `<input type="date" / "datetime-local" / "time">` 一致：
 * 任意分段均可单独清空为占位符（`yyyy` / `mm` / `dd` / `--`），仅当所需全部分段有效且非半输入态时才触发提交。
 */
data class TemporalSegmentDraft(
    /** 公历年份（1..9999），为空时显示 `yyyy`。 */
    val year: Int? = null,
    /** 公历月份（1..12），为空时显示 `mm`。 */
    val month: Int? = null,
    /** 公历日期（1..当月最大天数），为空时显示 `dd`。 */
    val day: Int? = null,
    /** 24 小时制小时（0..23），用于 24 小时制或完整换算后的时刻。 */
    val hour24: Int? = null,
    /** 12 小时制小时（1..12），用于 12 小时制下尚未填写上下午时保留输入。 */
    val hour12: Int? = null,
    /** 12 小时制上下午标记（false 表示上午，true 表示下午）。 */
    val isPm: Boolean? = null,
    /** 分钟（0..59），为空时显示 `--`。 */
    val minute: Int? = null,
    /** 当前激活分段尚未完成的多位数字输入缓冲（例如 `"0"`、`"202"`）。 */
    val typingBuffer: String = "",
    /** 自外部值同步以来用户是否真正修改过任意分段。 */
    val dirty: Boolean = false,
)

/**
 * 单次键盘或分段操作的状态迁移结果。
 */
data class TemporalSegmentTransition(
    /** 更新后的完整分段草稿。 */
    val draft: TemporalSegmentDraft,
    /** 操作完成后应高亮的激活分段。 */
    val nextActiveSegment: TemporalFieldSegment,
    /** 本次操作是否完成了一个分段或完整修改，可立即校验并提交协议值。 */
    val shouldCommit: Boolean,
)

/**
 * 纯 KMP H5 分段日期/时间输入状态机（对标 Chromium `DateTimeFieldElement` 行为）。
 *
 * 负责分段顺序计算、逐位数字实时验证、唯一前缀自动跳段、大小月/闰年自动重算钳位、
 * 12/24 小时制联动、上下键循环步进与单段退格清空。
 */
object TemporalSegmentEngine {
    /**
     * 按字段类型、本地化日期顺序和 12/24 小时制返回从左到右的分段顺序。
     *
     * @param kind 时间语义类型。
     * @param dateOrder 本地化年月日顺序（YMD / DMY / MDY）。
     * @param twelveHourCycle 是否启用 12 小时制。
     * @return 有序分段列表。
     */
    fun segmentsFor(
        kind: TemporalKind,
        dateOrder: DateSegmentOrder,
        twelveHourCycle: Boolean,
    ): List<TemporalFieldSegment> = buildList {
        if (kind == TemporalKind.DATE || kind == TemporalKind.DATETIME) {
            when (dateOrder) {
                DateSegmentOrder.YMD -> addAll(listOf(TemporalFieldSegment.YEAR, TemporalFieldSegment.MONTH, TemporalFieldSegment.DAY))
                DateSegmentOrder.DMY -> addAll(listOf(TemporalFieldSegment.DAY, TemporalFieldSegment.MONTH, TemporalFieldSegment.YEAR))
                DateSegmentOrder.MDY -> addAll(listOf(TemporalFieldSegment.MONTH, TemporalFieldSegment.DAY, TemporalFieldSegment.YEAR))
            }
        }
        if (kind == TemporalKind.DATETIME || kind == TemporalKind.TIME) {
            add(TemporalFieldSegment.HOUR)
            add(TemporalFieldSegment.MINUTE)
            if (twelveHourCycle) add(TemporalFieldSegment.MERIDIEM)
        }
    }

    /**
     * 从已解析的公历分段构造初始化草稿（`dirty = false`）。
     *
     * @param parts 权威值拆解后的公历分段；为空时返回全空占位草稿。
     * @param kind 时间语义类型。
     * @return 与当前权威值同步的分段草稿。
     */
    fun fromParts(parts: CivilDateTimeParts?, kind: TemporalKind): TemporalSegmentDraft {
        if (parts == null) return TemporalSegmentDraft()
        val hasDate = kind == TemporalKind.DATE || kind == TemporalKind.DATETIME
        val hasTime = kind == TemporalKind.DATETIME || kind == TemporalKind.TIME
        val hour24 = if (hasTime) parts.hour.coerceIn(0, 23) else null
        val hour12 = hour24?.let { h ->
            val mod = h % 12
            if (mod == 0) 12 else mod
        }
        val isPm = hour24?.let { it >= 12 }
        return TemporalSegmentDraft(
            year = if (hasDate) parts.year else null,
            month = if (hasDate) parts.month else null,
            day = if (hasDate) parts.day else null,
            hour24 = hour24,
            hour12 = hour12,
            isPm = isPm,
            minute = if (hasTime) parts.minute.coerceIn(0, 59) else null,
            typingBuffer = "",
            dirty = false,
        )
    }

    /**
     * 判断当前草稿在指定时间类型下是否所有必需分段均为空。
     *
     * @param draft 当前分段草稿。
     * @param kind 时间语义类型。
     * @param twelveHourCycle 是否 12 小时制。
     * @return 全部分段都为空时返回 `true`。
     */
    fun isEmpty(draft: TemporalSegmentDraft, kind: TemporalKind, twelveHourCycle: Boolean): Boolean {
        val dateEmpty = draft.year == null && draft.month == null && draft.day == null
        val timeEmpty = if (twelveHourCycle) {
            draft.hour12 == null && draft.minute == null && draft.isPm == null
        } else {
            draft.hour24 == null && draft.minute == null
        }
        return when (kind) {
            TemporalKind.DATE -> dateEmpty
            TemporalKind.TIME -> timeEmpty
            TemporalKind.DATETIME -> dateEmpty && timeEmpty
        }
    }

    /**
     * 当所有必需分段都已填写合法值时，合成为完整 [CivilDateTimeParts] 并自动保证日期不超过当月最大天数。
     *
     * @param draft 当前分段草稿。
     * @param kind 时间语义类型。
     * @param twelveHourCycle 是否 12 小时制。
     * @return 完整合法的公历分段；仍有未填分段时返回 null。
     */
    fun toCompleteParts(
        draft: TemporalSegmentDraft,
        kind: TemporalKind,
        twelveHourCycle: Boolean,
    ): CivilDateTimeParts? {
        val clamped = clampDayForYearMonth(draft)
        val resolvedHour = if (twelveHourCycle) {
            val h12 = clamped.hour12
            val pm = clamped.isPm
            if (h12 != null && pm != null) toHour24(h12, pm) else null
        } else {
            clamped.hour24
        }
        return when (kind) {
            TemporalKind.DATE -> {
                val y = clamped.year ?: return null
                val m = clamped.month ?: return null
                val d = clamped.day ?: return null
                CivilDateTimeParts(year = y, month = m, day = d)
            }
            TemporalKind.TIME -> {
                val h = resolvedHour ?: return null
                val min = clamped.minute ?: return null
                CivilDateTimeParts(year = 2000, month = 1, day = 1, hour = h, minute = min)
            }
            TemporalKind.DATETIME -> {
                val y = clamped.year ?: return null
                val m = clamped.month ?: return null
                val d = clamped.day ?: return null
                val h = resolvedHour ?: return null
                val min = clamped.minute ?: return null
                CivilDateTimeParts(year = y, month = m, day = d, hour = h, minute = min)
            }
        }
    }

    /**
     * 返回单个分段在行内显示的定宽字符（含未填占位与键入中实时预览）。
     *
     * @param segment 当前渲染分段。
     * @param draft 当前草稿。
     * @param activeSegment 当前激活分段。
     * @param twelveHourCycle 是否 12 小时制。
     * @param amLabel 上午本地化文案。
     * @param pmLabel 下午本地化文案。
     * @return 分段展示文本与是否为占位状态（`Pair<展示文本, 是否占位>`）。
     */
    fun segmentDisplay(
        segment: TemporalFieldSegment,
        draft: TemporalSegmentDraft,
        activeSegment: TemporalFieldSegment?,
        twelveHourCycle: Boolean,
        amLabel: String,
        pmLabel: String,
    ): Pair<String, Boolean> {
        if (segment == activeSegment && draft.typingBuffer.isNotEmpty() && segment != TemporalFieldSegment.MERIDIEM) {
            val width = if (segment == TemporalFieldSegment.YEAR) 4 else 2
            return draft.typingBuffer.padStart(width, '0') to false
        }
        return when (segment) {
            TemporalFieldSegment.YEAR -> draft.year?.toString()?.padStart(4, '0')?.let { it to false } ?: ("yyyy" to true)
            TemporalFieldSegment.MONTH -> draft.month?.toString()?.padStart(2, '0')?.let { it to false } ?: ("mm" to true)
            TemporalFieldSegment.DAY -> draft.day?.toString()?.padStart(2, '0')?.let { it to false } ?: ("dd" to true)
            TemporalFieldSegment.HOUR -> {
                val value = if (twelveHourCycle) draft.hour12 else draft.hour24
                value?.toString()?.padStart(2, '0')?.let { it to false } ?: ("--" to true)
            }
            TemporalFieldSegment.MINUTE -> draft.minute?.toString()?.padStart(2, '0')?.let { it to false } ?: ("--" to true)
            TemporalFieldSegment.MERIDIEM -> when (draft.isPm) {
                true -> pmLabel to false
                false -> amLabel to false
                null -> "--" to true
            }
        }
    }

    /**
     * 处理在当前激活分段按下单个数字键（`'0'..'9'`）的状态迁移、实时校验、大小月/闰年重算与自动跳段。
     *
     * @param draft 当前草稿。
     * @param activeSegment 当前激活分段。
     * @param segments 当前控件有序分段列表。
     * @param digit 按下的数字字符。
     * @param twelveHourCycle 是否 12 小时制。
     * @param fallbackYear 当年份尚未填写时用于计算闰年 2 月最大天数的参考年。
     * @return 状态迁移结果（含是否自动跳往下一段及是否立即提交）。
     */
    fun handleDigit(
        draft: TemporalSegmentDraft,
        activeSegment: TemporalFieldSegment,
        segments: List<TemporalFieldSegment>,
        digit: Char,
        twelveHourCycle: Boolean,
        fallbackYear: Int,
    ): TemporalSegmentTransition {
        val raw = draft.typingBuffer + digit
        val number = raw.toIntOrNull() ?: return TemporalSegmentTransition(draft, activeSegment, shouldCommit = false)
        val nextSeg = nextSegmentOf(segments, activeSegment)

        return when (activeSegment) {
            TemporalFieldSegment.YEAR -> {
                if (raw.length < 4) {
                    val updated = draft.copy(
                        year = number.coerceIn(1, 9999),
                        typingBuffer = raw,
                        dirty = true,
                    )
                    TemporalSegmentTransition(clampDayForYearMonth(updated), activeSegment, shouldCommit = false)
                } else {
                    val updated = clampDayForYearMonth(
                        draft.copy(
                            year = number.coerceIn(1, 9999),
                            typingBuffer = "",
                            dirty = true,
                        ),
                    )
                    TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                }
            }

            TemporalFieldSegment.MONTH -> {
                if (raw.length == 1 && number in 2..9) {
                    val updated = clampDayForYearMonth(
                        draft.copy(month = number, typingBuffer = "", dirty = true),
                    )
                    TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                } else if (raw.length >= 2) {
                    val clampedMonth = number.coerceIn(1, 12)
                    val updated = clampDayForYearMonth(
                        draft.copy(month = clampedMonth, typingBuffer = "", dirty = true),
                    )
                    TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                } else {
                    val updated = clampDayForYearMonth(
                        draft.copy(month = if (number == 1) 1 else draft.month, typingBuffer = raw, dirty = true),
                    )
                    TemporalSegmentTransition(updated, activeSegment, shouldCommit = false)
                }
            }

            TemporalFieldSegment.DAY -> {
                val maxDay = maxDayFor(draft, fallbackYear)
                val autoAdvanceThreshold = maxDay / 10
                if (raw.length == 1 && number > autoAdvanceThreshold) {
                    val updated = draft.copy(day = number.coerceIn(1, maxDay), typingBuffer = "", dirty = true)
                    TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                } else if (raw.length >= 2) {
                    val updated = draft.copy(day = number.coerceIn(1, maxDay), typingBuffer = "", dirty = true)
                    TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                } else {
                    val updated = draft.copy(day = if (number >= 1) number else draft.day, typingBuffer = raw, dirty = true)
                    TemporalSegmentTransition(updated, activeSegment, shouldCommit = false)
                }
            }

            TemporalFieldSegment.HOUR -> {
                if (twelveHourCycle) {
                    if (raw.length == 1 && number in 2..9) {
                        val updated = applyHour12(draft, number).copy(typingBuffer = "", dirty = true)
                        TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                    } else if (raw.length >= 2) {
                        val clamped = number.coerceIn(1, 12)
                        val updated = applyHour12(draft, clamped).copy(typingBuffer = "", dirty = true)
                        TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                    } else {
                        val preview = if (number == 1) applyHour12(draft, 1) else draft
                        TemporalSegmentTransition(preview.copy(typingBuffer = raw, dirty = true), activeSegment, shouldCommit = false)
                    }
                } else {
                    if (raw.length == 1 && number in 3..9) {
                        val updated = applyHour24(draft, number).copy(typingBuffer = "", dirty = true)
                        TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                    } else if (raw.length >= 2) {
                        val clamped = number.coerceIn(0, 23)
                        val updated = applyHour24(draft, clamped).copy(typingBuffer = "", dirty = true)
                        TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                    } else {
                        val updated = applyHour24(draft, number).copy(typingBuffer = raw, dirty = true)
                        TemporalSegmentTransition(updated, activeSegment, shouldCommit = false)
                    }
                }
            }

            TemporalFieldSegment.MINUTE -> {
                if (raw.length == 1 && number in 6..9) {
                    val updated = draft.copy(minute = number, typingBuffer = "", dirty = true)
                    TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                } else if (raw.length >= 2) {
                    val updated = draft.copy(minute = number.coerceIn(0, 59), typingBuffer = "", dirty = true)
                    TemporalSegmentTransition(updated, nextSeg, shouldCommit = true)
                } else {
                    val updated = draft.copy(minute = number, typingBuffer = raw, dirty = true)
                    TemporalSegmentTransition(updated, activeSegment, shouldCommit = false)
                }
            }

            TemporalFieldSegment.MERIDIEM -> TemporalSegmentTransition(draft, activeSegment, shouldCommit = false)
        }
    }

    /**
     * 处理 `↑` / `↓` 方向键步进当前分段，支持空段从当前时间起步、合法区间循环与大小月/闰年自动重算。
     *
     * @param draft 当前草稿。
     * @param activeSegment 当前激活分段。
     * @param step `+1` 增加，`-1` 减少。
     * @param twelveHourCycle 是否 12 小时制。
     * @param nowParts 设备当前时间，用于空段首次按上下键时的智能初值。
     * @return 更新后的分段草稿（`typingBuffer` 清空且标记 `shouldCommit = true`）。
     */
    fun handleStep(
        draft: TemporalSegmentDraft,
        activeSegment: TemporalFieldSegment,
        step: Int,
        twelveHourCycle: Boolean,
        nowParts: CivilDateTimeParts,
    ): TemporalSegmentTransition {
        val settled = commitPendingBuffer(draft, activeSegment, twelveHourCycle, nowParts.year)
        val updated = when (activeSegment) {
            TemporalFieldSegment.YEAR -> {
                val nextYear = settled.year?.let { (it + step).coerceIn(1, 9999) } ?: nowParts.year
                clampDayForYearMonth(settled.copy(year = nextYear, dirty = true))
            }
            TemporalFieldSegment.MONTH -> {
                val nextMonth = settled.month?.let { ((it - 1 + step + 12) % 12) + 1 }
                    ?: if (step > 0) 1 else 12
                clampDayForYearMonth(settled.copy(month = nextMonth, dirty = true))
            }
            TemporalFieldSegment.DAY -> {
                val maxDay = maxDayFor(settled, nowParts.year)
                val nextDay = settled.day?.let { ((it - 1 + step + maxDay) % maxDay) + 1 }
                    ?: if (step > 0) 1 else maxDay
                settled.copy(day = nextDay, dirty = true)
            }
            TemporalFieldSegment.HOUR -> {
                if (twelveHourCycle) {
                    val nextH12 = settled.hour12?.let { ((it - 1 + step + 12) % 12) + 1 }
                        ?: if (step > 0) 1 else 12
                    applyHour12(settled, nextH12).copy(dirty = true)
                } else {
                    val nextH24 = settled.hour24?.let { (it + step + 24) % 24 }
                        ?: if (step > 0) 0 else 23
                    applyHour24(settled, nextH24).copy(dirty = true)
                }
            }
            TemporalFieldSegment.MINUTE -> {
                val nextMin = settled.minute?.let { (it + step + 60) % 60 }
                    ?: if (step > 0) 0 else 59
                settled.copy(minute = nextMin, dirty = true)
            }
            TemporalFieldSegment.MERIDIEM -> {
                val nextPm = when (settled.isPm) {
                    null -> step < 0
                    true -> false
                    false -> true
                }
                applyMeridiem(settled, nextPm).copy(dirty = true)
            }
        }
        return TemporalSegmentTransition(updated, activeSegment, shouldCommit = true)
    }

    /**
     * 处理在 12 小时制上午/下午段按下 `A`（上午）或 `P`（下午）键。
     *
     * @param draft 当前草稿。
     * @param isPm true 表示下午，false 表示上午。
     * @return 更新后的迁移结果。
     */
    fun handleMeridiemSelect(
        draft: TemporalSegmentDraft,
        isPm: Boolean,
    ): TemporalSegmentTransition = TemporalSegmentTransition(
        draft = applyMeridiem(draft, isPm).copy(typingBuffer = "", dirty = true),
        nextActiveSegment = TemporalFieldSegment.MERIDIEM,
        shouldCommit = true,
    )

    /**
     * 处理按下分隔符（`/`、`-`、`.`、`:`）提前结束当前段输入并跳往下一分段。
     *
     * @param draft 当前草稿。
     * @param activeSegment 当前激活分段。
     * @param segments 有序分段列表。
     * @param twelveHourCycle 是否 12 小时制。
     * @param fallbackYear 参考年份。
     * @return 确认缓冲并前移分段后的结果。
     */
    fun handleSeparator(
        draft: TemporalSegmentDraft,
        activeSegment: TemporalFieldSegment,
        segments: List<TemporalFieldSegment>,
        twelveHourCycle: Boolean,
        fallbackYear: Int,
    ): TemporalSegmentTransition {
        val settled = commitPendingBuffer(draft, activeSegment, twelveHourCycle, fallbackYear)
        val nextSeg = nextSegmentOf(segments, activeSegment)
        return TemporalSegmentTransition(settled, nextSeg, shouldCommit = settled.dirty)
    }

    /**
     * 处理按下 `Backspace` 或 `Delete` 键：仅清空当前高亮分段为占位符，不动其他分段。
     *
     * @param draft 当前草稿。
     * @param activeSegment 当前激活分段。
     * @param twelveHourCycle 是否 12 小时制。
     * @return 清空当前段后的状态迁移结果。
     */
    fun handleClearSegment(
        draft: TemporalSegmentDraft,
        activeSegment: TemporalFieldSegment,
        twelveHourCycle: Boolean,
    ): TemporalSegmentTransition {
        val cleared = when (activeSegment) {
            TemporalFieldSegment.YEAR -> draft.copy(year = null, typingBuffer = "", dirty = true)
            TemporalFieldSegment.MONTH -> draft.copy(month = null, typingBuffer = "", dirty = true)
            TemporalFieldSegment.DAY -> draft.copy(day = null, typingBuffer = "", dirty = true)
            TemporalFieldSegment.HOUR -> if (twelveHourCycle) {
                draft.copy(hour12 = null, hour24 = null, typingBuffer = "", dirty = true)
            } else {
                draft.copy(hour24 = null, hour12 = null, isPm = null, typingBuffer = "", dirty = true)
            }
            TemporalFieldSegment.MINUTE -> draft.copy(minute = null, typingBuffer = "", dirty = true)
            TemporalFieldSegment.MERIDIEM -> draft.copy(isPm = null, hour24 = null, typingBuffer = "", dirty = true)
        }
        return TemporalSegmentTransition(cleared, activeSegment, shouldCommit = true)
    }

    /**
     * 在切换分段、按 Enter 或失去焦点时，把尚未敲满位数的数字缓冲安全落位（如单敲 `"0"` 钳位为合法最小值 `1`）。
     *
     * @param draft 当前草稿。
     * @param activeSegment 当前激活分段。
     * @param twelveHourCycle 是否 12 小时制。
     * @param fallbackYear 参考年份。
     * @return 清空缓冲并完成合法钳位后的草稿。
     */
    fun commitPendingBuffer(
        draft: TemporalSegmentDraft,
        activeSegment: TemporalFieldSegment,
        twelveHourCycle: Boolean,
        fallbackYear: Int,
    ): TemporalSegmentDraft {
        if (draft.typingBuffer.isEmpty()) return draft
        val number = draft.typingBuffer.toIntOrNull() ?: return draft.copy(typingBuffer = "")
        val settled = when (activeSegment) {
            TemporalFieldSegment.YEAR -> clampDayForYearMonth(draft.copy(year = number.coerceIn(1, 9999)))
            TemporalFieldSegment.MONTH -> clampDayForYearMonth(draft.copy(month = number.coerceIn(1, 12)))
            TemporalFieldSegment.DAY -> draft.copy(day = number.coerceIn(1, maxDayFor(draft, fallbackYear)))
            TemporalFieldSegment.HOUR -> if (twelveHourCycle) {
                applyHour12(draft, number.coerceIn(1, 12))
            } else {
                applyHour24(draft, number.coerceIn(0, 23))
            }
            TemporalFieldSegment.MINUTE -> draft.copy(minute = number.coerceIn(0, 59))
            TemporalFieldSegment.MERIDIEM -> draft
        }
        return settled.copy(typingBuffer = "")
    }

    /**
     * 当年份或月份变化时自动把已填日期钳位至当月最大天数（处理 2 月 28/29 天与 30/31 天大小月）。
     *
     * @param draft 待钳位草稿。
     * @return 日期合法的新草稿。
     */
    private fun clampDayForYearMonth(draft: TemporalSegmentDraft): TemporalSegmentDraft {
        val month = draft.month ?: return draft
        val day = draft.day ?: return draft
        // 若用户只填了月/日尚未填年，暂按闰年 2024 放行 2 月 29 日，待填完年份后再按真实闰年重算。
        val effectiveYear = draft.year ?: 2024
        val maxDay = TemporalCalendarMath.daysInMonth(effectiveYear, month)
        return if (day > maxDay) draft.copy(day = maxDay) else draft
    }

    /**
     * 计算当前草稿上下文中日期段允许的最大天数。
     *
     * @param draft 当前草稿。
     * @param fallbackYear 未填年份时的默认年份。
     * @return 当月最大天数（28..31）。
     */
    private fun maxDayFor(draft: TemporalSegmentDraft, fallbackYear: Int): Int {
        val month = draft.month ?: return 31
        val year = draft.year ?: fallbackYear
        return TemporalCalendarMath.daysInMonth(year, month)
    }

    /**
     * 更新 24 小时制小时并同步 12 小时制展示字段。
     *
     * @param draft 当前草稿。
     * @param hour24 24 小时制小时（0..23）。
     * @return 同步后的草稿。
     */
    private fun applyHour24(draft: TemporalSegmentDraft, hour24: Int): TemporalSegmentDraft {
        val clamped = hour24.coerceIn(0, 23)
        val mod = clamped % 12
        val hour12 = if (mod == 0) 12 else mod
        return draft.copy(hour24 = clamped, hour12 = hour12, isPm = clamped >= 12)
    }

    /**
     * 更新 12 小时制小时，并在上下午已知时同步 24 小时制数值。
     *
     * @param draft 当前草稿。
     * @param hour12 12 小时制小时（1..12）。
     * @return 同步后的草稿。
     */
    private fun applyHour12(draft: TemporalSegmentDraft, hour12: Int): TemporalSegmentDraft {
        val clamped = hour12.coerceIn(1, 12)
        val hour24 = draft.isPm?.let { pm -> toHour24(clamped, pm) }
        return draft.copy(hour12 = clamped, hour24 = hour24)
    }

    /**
     * 更新上下午标记，并在 12 小时制小时已知时同步 24 小时制数值。
     *
     * @param draft 当前草稿。
     * @param isPm 是否下午。
     * @return 同步后的草稿。
     */
    private fun applyMeridiem(draft: TemporalSegmentDraft, isPm: Boolean): TemporalSegmentDraft {
        val hour24 = draft.hour12?.let { h12 -> toHour24(h12, isPm) }
        return draft.copy(isPm = isPm, hour24 = hour24)
    }

    /**
     * 将 12 小时制小时与上下午标记换算为 24 小时制（0..23）。
     *
     * @param hour12 12 小时制小时（1..12）。
     * @param isPm 是否下午。
     * @return 24 小时制小时（0..23）。
     */
    private fun toHour24(hour12: Int, isPm: Boolean): Int {
        val base = hour12 % 12
        return if (isPm) base + 12 else base
    }

    /**
     * 返回有序列表中的下一个分段；已在末尾时停留在末段。
     *
     * @param segments 有序分段列表。
     * @param current 当前分段。
     * @return 下一分段或当前末段。
     */
    private fun nextSegmentOf(
        segments: List<TemporalFieldSegment>,
        current: TemporalFieldSegment,
    ): TemporalFieldSegment {
        val index = segments.indexOf(current)
        return if (index in 0 until segments.lastIndex) segments[index + 1] else current
    }
}

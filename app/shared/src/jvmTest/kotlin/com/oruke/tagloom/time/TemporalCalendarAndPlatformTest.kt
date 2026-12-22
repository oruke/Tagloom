package com.oruke.tagloom.time

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 验证纯 KMP 公历日历计算和 JVM 平台 date/datetime/time 编解码与夏令时严格校验。 */
class TemporalCalendarAndPlatformTest {
    /** 验证闰年、月天数、星期推算以及本地化日期分段顺序与 12/24 小时制检测。 */
    @Test
    fun computesGregorianCalendarAndLocaleSegmentRules() {
        assertTrue(TemporalCalendarMath.isLeapYear(2000))
        assertTrue(TemporalCalendarMath.isLeapYear(2024))
        assertFalse(TemporalCalendarMath.isLeapYear(1900))
        assertFalse(TemporalCalendarMath.isLeapYear(2026))

        assertEquals(29, TemporalCalendarMath.daysInMonth(2024, 2))
        assertEquals(28, TemporalCalendarMath.daysInMonth(2026, 2))
        assertEquals(30, TemporalCalendarMath.daysInMonth(2026, 4))
        assertEquals(31, TemporalCalendarMath.daysInMonth(2026, 7))

        // 2026-09-16 为周三（2），2026-09-20 为周日（6），2026-09-21 为周一（0）
        assertEquals(2, TemporalCalendarMath.dayOfWeekMondayFirst(2026, 9, 16))
        assertEquals(6, TemporalCalendarMath.dayOfWeekMondayFirst(2026, 9, 20))
        assertEquals(0, TemporalCalendarMath.dayOfWeekMondayFirst(2026, 9, 21))

        val zhSystem = SystemDateTimeSettings("zh-CN", "Asia/Shanghai", "yyyy/M/d", "HH:mm")
        assertEquals(DateSegmentOrder.YMD, TemporalCalendarMath.resolveDateSegmentOrder(DateTimePreferences(), zhSystem))
        assertEquals("/", TemporalCalendarMath.resolveDateSeparator(DateTimePreferences(), zhSystem))
        assertFalse(TemporalCalendarMath.isTwelveHourCycle(DateTimePreferences(), zhSystem))

        val dmyPrefs = DateTimePreferences(dateFormat = DateDisplayFormat.CUSTOM, customDatePattern = "dd.MM.yyyy", hourCycle = DisplayHourCycle.TWELVE)
        assertEquals(DateSegmentOrder.DMY, TemporalCalendarMath.resolveDateSegmentOrder(dmyPrefs, zhSystem))
        assertEquals(".", TemporalCalendarMath.resolveDateSeparator(dmyPrefs, zhSystem))
        assertTrue(TemporalCalendarMath.isTwelveHourCycle(dmyPrefs, zhSystem))

        val mdyPrefs = DateTimePreferences(dateFormat = DateDisplayFormat.MONTH_FIRST)
        assertEquals(DateSegmentOrder.MDY, TemporalCalendarMath.resolveDateSegmentOrder(mdyPrefs, zhSystem))
    }

    /** 验证 JVM 平台对 TIME、DATE、DATETIME 的格式化、解析、拆分与合并以及夏令时边界拦截。 */
    @Test
    fun roundTripsTemporalKindsAndEnforcesDstChecks() {
        val system = SystemDateTimeSettings("zh-CN", "Asia/Shanghai", "yyyy/M/d", "HH:mm")
        val platform = JvmDateTimePlatform { system }

        // 1. TIME 24 小时制、紧凑数字与全角冒号
        val prefs24 = DateTimePreferences(hourCycle = DisplayHourCycle.TWENTY_FOUR)
        assertEquals("09:05", platform.formatTemporal("09:05", TemporalKind.TIME, prefs24, system))
        assertEquals("09:05", platform.parseTemporal("9:5", TemporalKind.TIME, prefs24, system))
        assertEquals("09:30", platform.parseTemporal("9：30", TemporalKind.TIME, prefs24, system))
        assertEquals("09:30", platform.parseTemporal("930", TemporalKind.TIME, prefs24, system))
        assertEquals("14:30", platform.parseTemporal("1430", TemporalKind.TIME, prefs24, system))
        assertEquals("14:30", platform.parseTemporal("14:30:45", TemporalKind.TIME, prefs24, system))
        val timeParts = platform.decomposeTemporal("14:30", TemporalKind.TIME, prefs24, system)!!
        assertEquals(14, timeParts.hour)
        assertEquals(30, timeParts.minute)
        assertEquals("14:30", platform.composeTemporal(timeParts, TemporalKind.TIME, prefs24, system))

        val prefs12 = DateTimePreferences(hourCycle = DisplayHourCycle.TWELVE)
        val formatted12 = platform.formatTemporal("14:30", TemporalKind.TIME, prefs12, system)
        assertEquals("14:30", platform.parseTemporal(formatted12, TemporalKind.TIME, prefs12, system))
        val invalidTime = assertFailsWith<TemporalInputException> {
            platform.parseTemporal("25:00", TemporalKind.TIME, prefs24, system)
        }
        assertEquals(TemporalInputError.INVALID, invalidTime.reason)

        // 2. DATE 往返与紧凑/灵活输入
        assertEquals("2026-09-18", platform.parseTemporal("20260918", TemporalKind.DATE, prefs24, system))
        assertEquals("2026-09-06", platform.parseTemporal("2026.9.6", TemporalKind.DATE, prefs24, system))
        val dateParts = platform.decomposeTemporal("2026-09-16", TemporalKind.DATE, prefs24, system)!!
        assertEquals(2026, dateParts.year)
        assertEquals(9, dateParts.month)
        assertEquals(16, dateParts.day)
        assertEquals("2026-09-16", platform.composeTemporal(dateParts, TemporalKind.DATE, prefs24, system))

        // 3. H5 分段状态机：逐位键入自动跳段、超界钳位、闰年与大小月自动重算、单段退格清空
        val dateSegs = TemporalSegmentEngine.segmentsFor(TemporalKind.DATE, DateSegmentOrder.YMD, twelveHourCycle = false)
        var draft = TemporalSegmentDraft()
        var active = TemporalFieldSegment.YEAR
        // 连续输入 "2024" -> 年份完成并自动跳至月份
        for (ch in "2024") {
            val t = TemporalSegmentEngine.handleDigit(draft, active, dateSegs, ch, false, 2026)
            draft = t.draft
            active = t.nextActiveSegment
        }
        assertEquals(2024, draft.year)
        assertEquals(TemporalFieldSegment.MONTH, active)
        // 月份输入 '2'（唯一前缀 02）-> 立即确认并自动跳至日期
        val afterMonth = TemporalSegmentEngine.handleDigit(draft, active, dateSegs, '2', false, 2026)
        assertEquals(2, afterMonth.draft.month)
        assertEquals(TemporalFieldSegment.DAY, afterMonth.nextActiveSegment)
        // 闰年 2024 年 2 月输入 "29" -> 合法保留 29 日
        val d1 = TemporalSegmentEngine.handleDigit(afterMonth.draft, TemporalFieldSegment.DAY, dateSegs, '2', false, 2026)
        val d2 = TemporalSegmentEngine.handleDigit(d1.draft, TemporalFieldSegment.DAY, dateSegs, '9', false, 2026)
        assertEquals(29, d2.draft.day)
        // 年份按 ↑ 变为平年 2025 -> 自动重算把 2 月 29 日钳位为 2 月 28 日
        val steppedYear = TemporalSegmentEngine.handleStep(d2.draft, TemporalFieldSegment.YEAR, 1, false, CivilDateTimeParts(2026, 9, 16))
        assertEquals(2025, steppedYear.draft.year)
        assertEquals(28, steppedYear.draft.day)
        // 大小月联动：01/31 把月份改为 04 -> 自动重算为 04/30
        val jan31 = TemporalSegmentDraft(year = 2026, month = 1, day = 31)
        val apr = TemporalSegmentEngine.handleDigit(jan31, TemporalFieldSegment.MONTH, dateSegs, '4', false, 2026)
        assertEquals(4, apr.draft.month)
        assertEquals(30, apr.draft.day)
        // 2 月日输入 '3'（因为 30 > 28）-> 立即确认为 03 日且自动跳段
        val feb = TemporalSegmentDraft(year = 2026, month = 2)
        val febDay3 = TemporalSegmentEngine.handleDigit(feb, TemporalFieldSegment.DAY, dateSegs, '3', false, 2026)
        assertEquals(3, febDay3.draft.day)
        assertTrue(febDay3.shouldCommit)
        // 退格仅清空当前段，不影响其他分段
        val clearedMonth = TemporalSegmentEngine.handleClearSegment(apr.draft, TemporalFieldSegment.MONTH, false)
        assertEquals(2026, clearedMonth.draft.year)
        assertEquals(null, clearedMonth.draft.month)
        assertEquals(30, clearedMonth.draft.day)

        // 3. DATETIME 夏令时不存与歧义时间严格报错
        val nyPrefs = DateTimePreferences(zoneId = "America/New_York", dateFormat = DateDisplayFormat.ISO, hourCycle = DisplayHourCycle.TWENTY_FOUR)
        val nonexistent = assertFailsWith<TemporalInputException> {
            platform.composeTemporal(CivilDateTimeParts(2026, 3, 8, 2, 30), TemporalKind.DATETIME, nyPrefs, system)
        }
        assertEquals(TemporalInputError.NONEXISTENT, nonexistent.reason)

        val ambiguous = assertFailsWith<TemporalInputException> {
            platform.composeTemporal(CivilDateTimeParts(2026, 11, 1, 1, 30), TemporalKind.DATETIME, nyPrefs, system)
        }
        assertEquals(TemporalInputError.AMBIGUOUS, ambiguous.reason)
    }
}

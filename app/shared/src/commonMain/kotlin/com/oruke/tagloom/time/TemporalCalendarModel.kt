package com.oruke.tagloom.time

import com.oruke.tagloom.core.domain.property.PropertyValueValidator

/**
 * 区分统一日期时间组件处理的三种时间语义类型。
 */
enum class TemporalKind {
    /** 无时区纯日期（`YYYY-MM-DD`）。 */
    DATE,

    /** 带时区/UTC 瞬时语义的日期时间（ISO-8601）。 */
    DATETIME,

    /** 无日期无时区的本地时间（规范存储 `HH:mm`，兼容解析 `HH:mm:ss`）。 */
    TIME,
}

/**
 * 表示已换算到目标显示时区的本地公历日期与时钟分段，供分段键盘输入和月历/时间选择面板共享。
 */
data class CivilDateTimeParts(
    /** 公历四位年份（1..9999）。 */
    val year: Int,
    /** 公历月份（1..12）。 */
    val month: Int,
    /** 当月公历日（1..31）。 */
    val day: Int,
    /** 24 小时制小时（0..23）。 */
    val hour: Int = 0,
    /** 分钟（0..59）。 */
    val minute: Int = 0,
    /** 秒（0..59）。 */
    val second: Int = 0,
) {
    /**
     * 规范化日期日数不超过当前年月的实际天数上限。
     *
     * @return 日数合法的新 [CivilDateTimeParts]。
     */
    fun clampedDay(): CivilDateTimeParts {
        val safeYear = year.coerceIn(1, 9999)
        val safeMonth = month.coerceIn(1, 12)
        val maxDay = TemporalCalendarMath.daysInMonth(safeYear, safeMonth)
        return copy(
            year = safeYear,
            month = safeMonth,
            day = day.coerceIn(1, maxDay),
            hour = hour.coerceIn(0, 23),
            minute = minute.coerceIn(0, 59),
            second = second.coerceIn(0, 59),
        )
    }
}

/**
 * 描述根据当前本地化日期模式解析出的年月日分段顺序。
 */
enum class DateSegmentOrder {
    /** 年 - 月 - 日（例如 `yyyy-MM-dd`、`yyyy/MM/dd`）。 */
    YMD,

    /** 日 - 月 - 年（例如 `dd/MM/yyyy`）。 */
    DMY,

    /** 月 - 日 - 年（例如 `MM/dd/yyyy`）。 */
    MDY,
}

/**
 * 平台无关的纯公历历法计算、ISO 文本拆装与本地化格式特征探测工具。
 */
object TemporalCalendarMath {
    /**
     * 判断指定公历年份是否为闰年。
     *
     * @param year 公历年份。
     * @return 为闰年时返回 `true`。
     */
    fun isLeapYear(year: Int): Boolean =
        year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)

    /**
     * 返回指定公历年月的总天数。
     *
     * @param year 公历年份。
     * @param month 月份（1..12）。
     * @return 当月天数（28..31）。
     */
    fun daysInMonth(year: Int, month: Int): Int = when (month) {
        2 -> if (isLeapYear(year)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }

    /**
     * 使用 Sakamoto 算法计算指定公历日期的星期序号（周一为 `0`，周日为 `6`）。
     *
     * @param year 公历年份（>= 1）。
     * @param month 月份（1..12）。
     * @param day 日期（1..31）。
     * @return `0` 代表周一，`6` 代表周日。
     */
    fun dayOfWeekMondayFirst(year: Int, month: Int, day: Int): Int {
        val offsets = intArrayOf(0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4)
        val adjustedYear = if (month < 3) year - 1 else year
        val sundayFirst = (
            adjustedYear + adjustedYear / 4 - adjustedYear / 100 + adjustedYear / 400 +
                offsets[month - 1] + day
            ) % 7
        val normalizedSunday = (sundayFirst + 7) % 7
        return (normalizedSunday + 6) % 7
    }

    /**
     * 构造规范 ISO 纯日期文本 `YYYY-MM-DD`。
     *
     * @param year 公历年。
     * @param month 月（1..12）。
     * @param day 日（1..31）。
     * @return 补零后的标准 ISO 日期。
     */
    fun formatIsoDate(year: Int, month: Int, day: Int): String =
        "${year.toString().padStart(4, '0')}-${month.toString().padStart(2, '0')}-${day.toString().padStart(2, '0')}"

    /**
     * 构造规范本地时间文本（默认 `HH:mm`，可选带秒 `HH:mm:ss`）。
     *
     * @param hour 24 小时制小时（0..23）。
     * @param minute 分钟（0..59）。
     * @param second 秒（0..59）。
     * @param includeSeconds 是否附加秒位。
     * @return 补零后的标准本地时间。
     */
    fun formatIsoTime(hour: Int, minute: Int, second: Int = 0, includeSeconds: Boolean = false): String {
        val base = "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"
        return if (includeSeconds) "$base:${second.toString().padStart(2, '0')}" else base
    }

    /**
     * 解析规范 ISO 日期 `YYYY-MM-DD` 为历法分段。
     *
     * @param value 日期文本。
     * @return 合法时返回对应分段，否则返回空。
     */
    fun parseIsoDateParts(value: String): CivilDateTimeParts? {
        val trimmed = value.trim()
        if (!PropertyValueValidator.acceptsDate(trimmed)) return null
        return CivilDateTimeParts(
            year = trimmed.substring(0, 4).toInt(),
            month = trimmed.substring(5, 7).toInt(),
            day = trimmed.substring(8, 10).toInt(),
        )
    }

    /**
     * 解析规范本地时间 `HH:mm` 或 `HH:mm:ss` 为时钟分段。
     *
     * @param value 本地时间文本。
     * @return 合法时返回对应分段（日期固定为占位 `2000-01-01`），否则返回空。
     */
    fun parseIsoTimeParts(value: String): CivilDateTimeParts? {
        val trimmed = value.trim()
        if (!PropertyValueValidator.acceptsTime(trimmed)) return null
        val hour = trimmed.substring(0, 2).toInt()
        val minute = trimmed.substring(3, 5).toInt()
        val second = if (trimmed.length >= 8) trimmed.substring(6, 8).toInt() else 0
        return CivilDateTimeParts(
            year = 2000,
            month = 1,
            day = 1,
            hour = hour,
            minute = minute,
            second = second,
        )
    }

    /**
     * 从本地化日期模式字符串探测年/月/日分段排列顺序（忽略引号内的字面量）。
     *
     * @param pattern 当前生效的日期格式模式。
     * @return 对应分段顺序枚举，无法识别时回退 [DateSegmentOrder.YMD]。
     */
    fun resolveDateSegmentOrder(pattern: String): DateSegmentOrder {
        val order = mutableListOf<Char>()
        var quoted = false
        for (ch in pattern) {
            if (ch == '\'') {
                quoted = !quoted
                continue
            }
            if (!quoted && ch in setOf('y', 'M', 'd') && ch !in order) {
                order += ch
            }
        }
        return when {
            order.startsWith('d', 'M', 'y') -> DateSegmentOrder.DMY
            order.startsWith('M', 'd', 'y') -> DateSegmentOrder.MDY
            else -> DateSegmentOrder.YMD
        }
    }

    /**
     * 从日期格式模式中提取分段分隔符，用于 H5 风格原位分段展示。
     *
     * @param pattern 当前生效日期格式。
     * @return 分隔符文本（常见 `-`、`/`、`.`）。
     */
    fun resolveDateSeparator(pattern: String): String = when {
        '/' in pattern -> "/"
        '.' in pattern -> "."
        '-' in pattern -> "-"
        else -> "/"
    }

    /**
     * 按设备显示偏好和系统规则解析当前生效的日期格式模式。
     *
     * @param preferences 本机日期时间显示偏好。
     * @param system 当前系统设置。
     * @return 生效的日期格式模板（例如 `yyyy-MM-dd`、`dd/MM/yyyy`、`M/d/yyyy`）。
     */
    fun effectiveDatePattern(preferences: DateTimePreferences, system: SystemDateTimeSettings): String = when (preferences.dateFormat) {
        DateDisplayFormat.SYSTEM -> system.datePattern
        DateDisplayFormat.ISO -> "yyyy-MM-dd"
        DateDisplayFormat.DAY_FIRST -> "dd/MM/yyyy"
        DateDisplayFormat.MONTH_FIRST -> "MM/dd/yyyy"
        DateDisplayFormat.CUSTOM -> preferences.customDatePattern.takeIf { it.isNotBlank() } ?: system.datePattern
    }

    /**
     * 从本机显示偏好和系统设置解析年/月/日分段排列顺序。
     *
     * @param preferences 本机日期时间显示偏好。
     * @param system 当前系统设置。
     * @return 对应分段顺序枚举。
     */
    fun resolveDateSegmentOrder(preferences: DateTimePreferences, system: SystemDateTimeSettings): DateSegmentOrder =
        resolveDateSegmentOrder(effectiveDatePattern(preferences, system))

    /**
     * 从本机显示偏好和系统设置解析日期分隔符。
     *
     * @param preferences 本机日期时间显示偏好。
     * @param system 当前系统设置。
     * @return 分隔符文本（`-`、`/`、`.`）。
     */
    fun resolveDateSeparator(preferences: DateTimePreferences, system: SystemDateTimeSettings): String =
        resolveDateSeparator(effectiveDatePattern(preferences, system))

    /**
     * 判断当前设备偏好与系统设置组合是否使用 12 小时制。
     *
     * @param preferences 本机日期时间显示偏好。
     * @param system 当前系统设置。
     * @return 启用 12 小时制时返回 `true`。
     */
    fun isTwelveHourCycle(preferences: DateTimePreferences, system: SystemDateTimeSettings): Boolean = when (preferences.hourCycle) {
        DisplayHourCycle.TWELVE -> true
        DisplayHourCycle.TWENTY_FOUR -> false
        DisplayHourCycle.SYSTEM -> {
            val pattern = system.timePattern
            pattern.contains('h') || pattern.contains('K') || pattern.contains('a')
        }
    }

    /** 辅助判断列表前缀是否严格匹配给定三字符序列。 */
    private fun List<Char>.startsWith(a: Char, b: Char, c: Char): Boolean =
        size >= 3 && this[0] == a && this[1] == b && this[2] == c
}

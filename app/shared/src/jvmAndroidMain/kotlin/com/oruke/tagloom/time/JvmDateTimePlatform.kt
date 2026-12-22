package com.oruke.tagloom.time

import com.oruke.tagloom.core.domain.property.PropertyValueValidator
import java.text.DateFormat
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** JVM 与 Android 共用的真实日期、时间与时区换算引擎，输入时显式检查夏令时分支。 */
class JvmDateTimePlatform(
    /** 系统格式读取器；Android 与 Windows 可提供原生用户覆盖。 */
    private val systemProvider: () -> SystemDateTimeSettings = ::javaSystemDateTimeSettings,
) : DateTimePlatform {
    /** @return 平台当前读取的系统规则，保留跟随系统与用户覆盖的区别。 */
    override fun systemSettings(): SystemDateTimeSettings = systemProvider()

    /**
     * 获取 IANA 时区目录及本地化名称。
     *
     * @param system 当前地区。
     * @return 含 UTC 的完整时区目录。
     */
    override fun timeZones(system: SystemDateTimeSettings): List<DisplayTimeZone> =
        (ZoneId.getAvailableZoneIds() + "UTC").sorted().map { id ->
            DisplayTimeZone(id, TimeZone.getTimeZone(id).getDisplayName(Locale.forLanguageTag(system.localeTag)))
        }

    /** @return 当前 UTC 时间。 */
    override fun currentTimestamp(): String = Instant.now().toString()

    /**
     * 按设备偏好显示日期、日期时间或纯时间；纯日期与纯时间永不换算时区。
     *
     * @param value 标准协议值。
     * @param kind 时间语义类型。
     * @param preferences 显示偏好。
     * @param system 当前设备规则。
     * @return 本地化文本；无法解析时保留原文。
     */
    override fun formatTemporal(
        value: String,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): String {
        if (value.isBlank()) return value
        return runCatching {
            when (kind) {
                TemporalKind.DATE -> {
                    val instant = LocalDate.parse(value).atStartOfDay().toInstant(ZoneOffset.UTC)
                    formatter(kind, preferences, system, "UTC").format(Date.from(instant))
                }
                TemporalKind.DATETIME -> {
                    val instant = OffsetDateTime.parse(value).toInstant()
                    formatter(kind, preferences, system, preferences.zoneId ?: system.zoneId)
                        .format(Date.from(instant))
                }
                TemporalKind.TIME -> {
                    val parts = TemporalCalendarMath.parseIsoTimeParts(value) ?: return value
                    val instant = LocalDateTime.of(2000, 1, 1, parts.hour, parts.minute, parts.second)
                        .toInstant(ZoneOffset.UTC)
                    formatter(kind, preferences, system, "UTC").format(Date.from(instant))
                }
            }
        }.getOrDefault(value)
    }

    /**
     * 严格解析本地化或 ISO 输入；夏令时回拨时要求显式偏移而不猜测早晚分支。
     *
     * @param value 本地化输入或标准 ISO 文本。
     * @param kind 时间语义类型。
     * @param preferences 编辑开始时偏好。
     * @param system 编辑开始时系统规则。
     * @return 规范协议值（`YYYY-MM-DD`、UTC ISO-8601 或 `HH:mm`）。
     */
    override fun parseTemporal(
        value: String,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): String {
        val text = value.trim().replace('：', ':')
        if (text.isEmpty()) return ""
        try {
            when (kind) {
                TemporalKind.DATE -> {
                    if (ISO_DATE.matches(text)) return LocalDate.parse(text).toString()
                    COMPACT_DATE.matchEntire(text)?.let { match ->
                        return LocalDate.of(
                            match.groupValues[1].toInt(),
                            match.groupValues[2].toInt(),
                            match.groupValues[3].toInt(),
                        ).toString()
                    }
                    FLEX_YMD_DATE.matchEntire(text)?.let { match ->
                        return LocalDate.of(
                            match.groupValues[1].toInt(),
                            match.groupValues[2].toInt(),
                            match.groupValues[3].toInt(),
                        ).toString()
                    }
                    val local = parseWithFormatter(text, kind, preferences, system)
                    return local.toLocalDate().toString()
                }
                TemporalKind.DATETIME -> {
                    if (ISO_DATE.matches(text.take(10)) && text.getOrNull(10) == 'T') {
                        return runCatching { OffsetDateTime.parse(text).toInstant().toString() }
                            .getOrElse {
                                val local = LocalDateTime.parse(text)
                                toUtcInstantStrict(local, preferences.zoneId ?: system.zoneId)
                            }
                    }
                    COMPACT_DATETIME.matchEntire(text)?.let { match ->
                        val local = LocalDateTime.of(
                            match.groupValues[1].toInt(),
                            match.groupValues[2].toInt(),
                            match.groupValues[3].toInt(),
                            match.groupValues[4].toInt(),
                            match.groupValues[5].toInt(),
                        )
                        return toUtcInstantStrict(local, preferences.zoneId ?: system.zoneId)
                    }
                    FLEX_YMD_DATETIME.matchEntire(text)?.let { match ->
                        val local = LocalDateTime.of(
                            match.groupValues[1].toInt(),
                            match.groupValues[2].toInt(),
                            match.groupValues[3].toInt(),
                            match.groupValues[4].toInt(),
                            match.groupValues[5].toInt(),
                        )
                        return toUtcInstantStrict(local, preferences.zoneId ?: system.zoneId)
                    }
                    val local = parseWithFormatter(text, kind, preferences, system)
                    return toUtcInstantStrict(local, preferences.zoneId ?: system.zoneId)
                }
                TemporalKind.TIME -> {
                    if (PropertyValueValidator.acceptsTime(text)) {
                        val parts = TemporalCalendarMath.parseIsoTimeParts(text)
                            ?: throw TemporalInputException(TemporalInputError.INVALID)
                        return TemporalCalendarMath.formatIsoTime(parts.hour, parts.minute)
                    }
                    // 兼容短形式 H:m / HH:mm（含中文全角冒号）及 3~4 位紧凑纯数字（如 930 / 1430）。
                    SHORT_TIME.matchEntire(text)?.let { match ->
                        val hour = match.groupValues[1].toInt()
                        val minute = match.groupValues[2].toInt()
                        if (hour in 0..23 && minute in 0..59) {
                            return TemporalCalendarMath.formatIsoTime(hour, minute)
                        }
                        throw TemporalInputException(TemporalInputError.INVALID)
                    }
                    COMPACT_TIME.matchEntire(text)?.let { match ->
                        val digits = match.value
                        val hour = if (digits.length == 3) digits.substring(0, 1).toInt() else digits.substring(0, 2).toInt()
                        val minute = digits.substring(digits.length - 2).toInt()
                        if (hour in 0..23 && minute in 0..59) {
                            return TemporalCalendarMath.formatIsoTime(hour, minute)
                        }
                        throw TemporalInputException(TemporalInputError.INVALID)
                    }
                    val local = parseWithFormatter(text, kind, preferences, system)
                    return TemporalCalendarMath.formatIsoTime(local.hour, local.minute)
                }
            }
        } catch (error: TemporalInputException) {
            throw error
        } catch (_: Exception) {
            throw TemporalInputException(TemporalInputError.INVALID)
        }
    }

    /**
     * 将权威协议值拆解为目标显示时区的历法分段。
     *
     * @param value 协议值文本。
     * @param kind 时间语义类型。
     * @param preferences 本机显示覆盖。
     * @param system 当前系统规则。
     * @return 解析后的历法分段，空值或非法值返回空。
     */
    override fun decomposeTemporal(
        value: String,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): CivilDateTimeParts? {
        if (value.isBlank()) return null
        return runCatching {
            when (kind) {
                TemporalKind.DATE -> TemporalCalendarMath.parseIsoDateParts(value)
                TemporalKind.TIME -> TemporalCalendarMath.parseIsoTimeParts(value)
                TemporalKind.DATETIME -> {
                    val zone = ZoneId.of(preferences.zoneId ?: system.zoneId)
                    val zoned = OffsetDateTime.parse(value).atZoneSameInstant(zone)
                    CivilDateTimeParts(
                        year = zoned.year,
                        month = zoned.monthValue,
                        day = zoned.dayOfMonth,
                        hour = zoned.hour,
                        minute = zoned.minute,
                        second = zoned.second,
                    )
                }
            }
        }.getOrNull()
    }

    /**
     * 将历法分段按严格历法与夏令时规则合成为规范协议值。
     *
     * @param parts 编辑后的公历分段。
     * @param kind 时间语义类型。
     * @param preferences 编辑开始时偏好。
     * @param system 编辑开始时系统规则。
     * @return 规范协议文本。
     */
    override fun composeTemporal(
        parts: CivilDateTimeParts,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): String {
        val safe = parts.clampedDay()
        return when (kind) {
            TemporalKind.DATE -> TemporalCalendarMath.formatIsoDate(safe.year, safe.month, safe.day)
            TemporalKind.TIME -> TemporalCalendarMath.formatIsoTime(safe.hour, safe.minute)
            TemporalKind.DATETIME -> {
                val local = LocalDateTime.of(safe.year, safe.month, safe.day, safe.hour, safe.minute, safe.second)
                toUtcInstantStrict(local, preferences.zoneId ?: system.zoneId)
            }
        }
    }

    /**
     * 读取当前时刻在用户生效时区下的公历分段。
     *
     * @param preferences 本机显示覆盖。
     * @param system 当前系统规则。
     * @return 当前本地公历分段。
     */
    override fun currentCivilParts(
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): CivilDateTimeParts {
        val zone = runCatching { ZoneId.of(preferences.zoneId ?: system.zoneId) }.getOrDefault(ZoneId.systemDefault())
        val now = Instant.now().atZone(zone)
        return CivilDateTimeParts(
            year = now.year,
            month = now.monthValue,
            day = now.dayOfMonth,
            hour = now.hour,
            minute = now.minute,
            second = 0,
        )
    }

    /** 使用严格非宽松格式化器按 UTC 解析墙上历法字段，避免自动归一化夏令时缺口。 */
    private fun parseWithFormatter(
        text: String,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): LocalDateTime {
        val parser = formatter(kind, preferences, system, "UTC")
        val position = ParsePosition(0)
        val date = parser.parse(text, position)
        if (date == null || position.index != text.length) {
            throw TemporalInputException(TemporalInputError.INVALID)
        }
        return date.toInstant().atOffset(ZoneOffset.UTC).toLocalDateTime()
    }

    /** 将本地日期时间按目标时区规则严格转换为 UTC ISO-8601，遇到夏令时缺口或歧义直接报错。 */
    private fun toUtcInstantStrict(local: LocalDateTime, zoneId: String): String {
        val offsets = ZoneId.of(zoneId).rules.getValidOffsets(local)
        if (offsets.isEmpty()) throw TemporalInputException(TemporalInputError.NONEXISTENT)
        if (offsets.size > 1) throw TemporalInputException(TemporalInputError.AMBIGUOUS)
        return local.toInstant(offsets.single()).toString()
    }

    /**
     * 为一次调用创建独立格式化器，避免 [SimpleDateFormat] 的共享线程状态。
     *
     * @param kind 时间语义类型。
     * @param preferences 显示覆盖。
     * @param system 系统规则。
     * @param zoneId 本次计算时区。
     * @return 严格解析的本地格式化器。
     */
    private fun formatter(
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
        zoneId: String,
    ): SimpleDateFormat {
        val pattern = when (kind) {
            TemporalKind.DATE -> preferences.datePattern(system)
            TemporalKind.TIME -> preferences.timePattern(system)
            TemporalKind.DATETIME -> "${preferences.datePattern(system)} ${preferences.timePattern(system)}"
        }
        return SimpleDateFormat(pattern, Locale.forLanguageTag(system.localeTag)).apply {
            isLenient = false
            timeZone = TimeZone.getTimeZone(ZoneId.of(zoneId))
        }
    }
}

/** @return JDK 系统地区、时区和短日期/时间格式；平台原生偏好读取失败时作为后备。 */
internal fun javaSystemDateTimeSettings(): SystemDateTimeSettings {
    val locale = Locale.getDefault(Locale.Category.FORMAT)
    return SystemDateTimeSettings(
        localeTag = locale.toLanguageTag(),
        zoneId = TimeZone.getDefault().toZoneId().id,
        datePattern = (DateFormat.getDateInstance(DateFormat.SHORT, locale) as SimpleDateFormat).toPattern(),
        timePattern = (DateFormat.getTimeInstance(DateFormat.SHORT, locale) as SimpleDateFormat).toPattern(),
    )
}

/** 只有完整 ISO 纯日期走协议解析，避免将本地日/月顺序误判为 ISO。 */
private val ISO_DATE = Regex("\\d{4}-\\d{2}-\\d{2}")

/** 8 位紧凑纯数字日期（YYYYMMDD）。 */
private val COMPACT_DATE = Regex("(\\d{4})(\\d{2})(\\d{2})")

/** 4 位年份开头的灵活年月日（支持 - / . 分隔与 1~2 位月日）。 */
private val FLEX_YMD_DATE = Regex("(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})")

/** 12 位紧凑纯数字日期时间（YYYYMMDDHHmm）。 */
private val COMPACT_DATETIME = Regex("(\\d{4})(\\d{2})(\\d{2})(\\d{2})(\\d{2})")

/** 4 位年份开头的灵活日期时间（支持 - / . 分隔与空格/T 连接）。 */
private val FLEX_YMD_DATETIME = Regex("(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})[\\sT]+(\\d{1,2}):(\\d{1,2})(?::\\d{1,2})?")

/** 兼容无前导零小时/分钟的 24 小时制短时间输入（例如 `9:30`、`9:5`）。 */
private val SHORT_TIME = Regex("(\\d{1,2}):(\\d{1,2})(?::\\d{1,2})?")

/** 3~4 位紧凑纯数字时间（例如 `930`、`0930`、`1430`）。 */
private val COMPACT_TIME = Regex("\\d{3,4}")

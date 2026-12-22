@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.oruke.tagloom.time

import com.oruke.tagloom.core.domain.property.PropertyValueValidator
import kotlinx.serialization.json.Json
import platform.Foundation.*
import kotlin.time.Clock
import kotlin.time.Instant

/** @return Apple 系统格式及当前设备的独立偏好；不依赖尚未装配的 iOS 工作区。 */
actual fun createDateTimeEnvironment(): DateTimeEnvironment =
    DateTimeEnvironment(AppleDateTimePlatform(), AppleDateTimePreferenceStore())

/** 使用 Foundation 的地区和时区规则，纯日期与纯时间始终在 UTC 基准下格式化。 */
private class AppleDateTimePlatform : DateTimePlatform {
    /** @return 当前 Apple 地区、时区和用户短日期/时间格式。 */
    override fun systemSettings(): SystemDateTimeSettings {
        val locale = NSLocale.currentLocale
        val date = NSDateFormatter().apply {
            this.locale = locale
            dateStyle = NSDateFormatterShortStyle
            timeStyle = NSDateFormatterNoStyle
        }
        val time = NSDateFormatter().apply {
            this.locale = locale
            dateStyle = NSDateFormatterNoStyle
            timeStyle = NSDateFormatterShortStyle
        }
        return SystemDateTimeSettings(
            locale.localeIdentifier,
            NSTimeZone.localTimeZone.name,
            date.dateFormat,
            time.dateFormat,
        )
    }

    /**
     * 提供 Apple 当前支持的时区。
     *
     * @param system 当前系统规则。
     * @return 含 UTC 的稳定时区列表。
     */
    override fun timeZones(system: SystemDateTimeSettings): List<DisplayTimeZone> =
        (NSTimeZone.knownTimeZoneNames.filterIsInstance<String>() + "UTC").distinct().sorted()
            .map { DisplayTimeZone(it, it) }

    /** @return 当前 UTC 时间。 */
    override fun currentTimestamp(): String = Clock.System.now().toString()

    /**
     * 显示协议日期、日期时间或纯时间，无法解析时保留原文。
     *
     * @param value 标准协议值。
     * @param kind 时间语义类型。
     * @param preferences 设备显示覆盖。
     * @param system 当前系统规则。
     * @return 本地化文本。
     */
    override fun formatTemporal(
        value: String,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): String = runCatching {
        if (value.isBlank()) {
            value
        } else {
            val instant = when (kind) {
                TemporalKind.DATE -> Instant.parse("${value}T00:00:00Z")
                TemporalKind.DATETIME -> Instant.parse(value)
                TemporalKind.TIME -> {
                    val parts = TemporalCalendarMath.parseIsoTimeParts(value) ?: return value
                    val sec = parts.second.toString().padStart(2, '0')
                    val hh = parts.hour.toString().padStart(2, '0')
                    val mm = parts.minute.toString().padStart(2, '0')
                    Instant.parse("2000-01-01T$hh:$mm:${sec}Z")
                }
            }
            val zoneId = if (kind == TemporalKind.DATETIME) preferences.zoneId ?: system.zoneId else "UTC"
            formatter(kind, preferences, system, zoneId)
                .stringFromDate(NSDate.dateWithTimeIntervalSince1970(instant.toEpochMilliseconds() / 1000.0))
        }
    }.getOrDefault(value)

    /**
     * 解析完整本地输入，通过格式化回读拒绝自动归一化的夏令时缺口和重复时刻。
     *
     * @param value 本地化文本或标准 ISO 文本。
     * @param kind 时间语义类型。
     * @param preferences 编辑开始时偏好。
     * @param system 编辑开始时系统规则。
     * @return 规范协议值文本。
     */
    override fun parseTemporal(
        value: String,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): String {
        val text = value.trim()
        if (text.isEmpty()) return ""
        try {
            when (kind) {
                TemporalKind.DATE -> {
                    if (Regex("\\d{4}-\\d{2}-\\d{2}").matches(text)) {
                        Instant.parse("${text}T00:00:00Z")
                        return text
                    }
                    val parser = formatter(kind, preferences, system, "UTC")
                    val date = parser.dateFromString(text) ?: throw TemporalInputException(TemporalInputError.INVALID)
                    if (parser.stringFromDate(date) != text) throw TemporalInputException(TemporalInputError.INVALID)
                    return Instant.fromEpochMilliseconds((date.timeIntervalSince1970 * 1000).toLong()).toString().substringBefore('T')
                }
                TemporalKind.TIME -> {
                    if (PropertyValueValidator.acceptsTime(text)) {
                        val parts = TemporalCalendarMath.parseIsoTimeParts(text)
                            ?: throw TemporalInputException(TemporalInputError.INVALID)
                        return TemporalCalendarMath.formatIsoTime(parts.hour, parts.minute)
                    }
                    val parser = formatter(kind, preferences, system, "UTC")
                    val date = parser.dateFromString(text) ?: throw TemporalInputException(TemporalInputError.INVALID)
                    val iso = Instant.fromEpochMilliseconds((date.timeIntervalSince1970 * 1000).toLong()).toString()
                    return iso.substringAfter('T').take(5)
                }
                TemporalKind.DATETIME -> {
                    if (Regex("\\d{4}-\\d{2}-\\d{2}T.*").matches(text)) return Instant.parse(text).toString()
                    val zoneId = preferences.zoneId ?: system.zoneId
                    val parser = formatter(kind, preferences, system, zoneId)
                    val date = parser.dateFromString(text) ?: throw TemporalInputException(TemporalInputError.INVALID)
                    if (parser.stringFromDate(date) != text) throw TemporalInputException(TemporalInputError.NONEXISTENT)
                    // 检查相邻时间点的同一墙上时刻，拒绝平台默认选择的夏令时分支。
                    for (offset in listOf(-7200, -3600, -1800, 1800, 3600, 7200)) {
                        if (parser.stringFromDate(date.dateByAddingTimeInterval(offset.toDouble())) == text) {
                            throw TemporalInputException(TemporalInputError.AMBIGUOUS)
                        }
                    }
                    return Instant.fromEpochMilliseconds((date.timeIntervalSince1970 * 1000).toLong()).toString()
                }
            }
        } catch (error: TemporalInputException) {
            throw error
        } catch (_: Exception) {
            throw TemporalInputException(TemporalInputError.INVALID)
        }
    }

    /** 将权威协议值拆解为目标时区下的本地公历分段。 */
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
                    val instant = Instant.parse(value)
                    val nsDate = NSDate.dateWithTimeIntervalSince1970(instant.toEpochMilliseconds() / 1000.0)
                    civilPartsFromNsDate(nsDate, preferences.zoneId ?: system.zoneId)
                }
            }
        }.getOrNull()
    }

    /** 将用户编辑后的公历分段合成为规范协议值。 */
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
                val zoneId = preferences.zoneId ?: system.zoneId
                val isoLocal = "${TemporalCalendarMath.formatIsoDate(safe.year, safe.month, safe.day)} " +
                    TemporalCalendarMath.formatIsoTime(safe.hour, safe.minute, safe.second, includeSeconds = true)
                val parser = NSDateFormatter().apply {
                    locale = NSLocale("en_US_POSIX")
                    timeZone = requireNotNull(NSTimeZone.timeZoneWithName(zoneId))
                    lenient = false
                    dateFormat = "yyyy-MM-dd HH:mm:ss"
                }
                val date = parser.dateFromString(isoLocal) ?: throw TemporalInputException(TemporalInputError.NONEXISTENT)
                if (parser.stringFromDate(date) != isoLocal) throw TemporalInputException(TemporalInputError.NONEXISTENT)
                for (offset in listOf(-7200, -3600, -1800, 1800, 3600, 7200)) {
                    if (parser.stringFromDate(date.dateByAddingTimeInterval(offset.toDouble())) == isoLocal) {
                        throw TemporalInputException(TemporalInputError.AMBIGUOUS)
                    }
                }
                Instant.fromEpochMilliseconds((date.timeIntervalSince1970 * 1000).toLong()).toString()
            }
        }
    }

    /** 返回当前时刻在生效时区下的公历分段。 */
    override fun currentCivilParts(
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): CivilDateTimeParts = civilPartsFromNsDate(NSDate(), preferences.zoneId ?: system.zoneId)

    /** 使用固定 Gregorian 日历在目标时区下提取公历分段。 */
    private fun civilPartsFromNsDate(nsDate: NSDate, zoneId: String): CivilDateTimeParts {
        val cal = NSCalendar(calendarIdentifier = NSCalendarIdentifierGregorian).apply {
            timeZone = NSTimeZone.timeZoneWithName(zoneId) ?: NSTimeZone.localTimeZone
        }
        val units = NSCalendarUnitYear or NSCalendarUnitMonth or NSCalendarUnitDay or
            NSCalendarUnitHour or NSCalendarUnitMinute or NSCalendarUnitSecond
        val comp = cal.components(units, fromDate = nsDate)
        return CivilDateTimeParts(
            year = comp.year.toInt(),
            month = comp.month.toInt(),
            day = comp.day.toInt(),
            hour = comp.hour.toInt(),
            minute = comp.minute.toInt(),
            second = comp.second.toInt(),
        )
    }

    /** 创建当前调用专用的 Foundation 格式化器。 */
    private fun formatter(
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
        zoneId: String,
    ): NSDateFormatter = NSDateFormatter().apply {
        locale = NSLocale(system.localeTag)
        timeZone = requireNotNull(NSTimeZone.timeZoneWithName(zoneId))
        lenient = false
        dateFormat = when (kind) {
            TemporalKind.DATE -> preferences.datePattern(system)
            TemporalKind.TIME -> preferences.timePattern(system)
            TemporalKind.DATETIME -> "${preferences.datePattern(system)} ${preferences.timePattern(system)}"
        }
    }
}

/** 将非业务显示偏好保存到应用本机 defaults，不加入工作区同步或快照。 */
private class AppleDateTimePreferenceStore : DateTimePreferenceStore {
    /** 用稳定键隔离显示偏好。 */
    private val key = "tagloom.date-time.preferences"

    /** 兼容后续新增字段。 */
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** @return 保存的偏好，读取失败时返回系统默认。 */
    override suspend fun load(): DateTimePreferences = runCatching {
        json.decodeFromString<DateTimePreferences>(NSUserDefaults.standardUserDefaults.stringForKey(key) ?: "{}")
    }.getOrDefault(DateTimePreferences())

    /**
     * 保存当前设备显示偏好。
     *
     * @param preferences 已校验的完整偏好。
     */
    override suspend fun save(preferences: DateTimePreferences) {
        NSUserDefaults.standardUserDefaults.setObject(json.encodeToString(preferences), forKey = key)
    }
}

package com.oruke.tagloom.time

/** 本机显示偏好持久化端口；实现不得写入工作区业务对象。 */
interface DateTimePreferenceStore {
    /** @return 已保存偏好；首次使用或不可读取时返回系统默认。 */
    suspend fun load(): DateTimePreferences

    /**
     * 持久化已校验偏好，失败时抛出异常供界面保留当前设置并重试。
     *
     * @param preferences 完整设备偏好。
     */
    suspend fun save(preferences: DateTimePreferences)
}

/** 本地化和时区平台端口，共享 UI 不引用 JVM 或 Apple 时间 API。 */
interface DateTimePlatform {
    /** @return 当前系统地区、日期格式、时间格式和时区。 */
    fun systemSettings(): SystemDateTimeSettings

    /**
     * 枚举可供用户搜索选择的时区。
     *
     * @param system 当前地区，决定名称语言。
     * @return 去重且稳定排序的时区目录。
     */
    fun timeZones(system: SystemDateTimeSettings): List<DisplayTimeZone>

    /** @return 当前 UTC ISO 时间，仅用于设置预览。 */
    fun currentTimestamp(): String

    /**
     * 将权威值转换为显示文本；损坏或未知格式原样保留，纯日期与纯时间永不换算时区。
     *
     * @param value ISO 日期、带偏移标准时间或 `HH:mm[:ss]` 本地时间。
     * @param dateOnly 是否为纯日期（兼容旧调用方）。
     * @param preferences 本机显示覆盖。
     * @param system 当前系统规则。
     * @return 本地化文本；不改写输入。
     */
    fun format(
        value: String,
        dateOnly: Boolean,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): String = formatTemporal(
        value = value,
        kind = if (dateOnly) TemporalKind.DATE else TemporalKind.DATETIME,
        preferences = preferences,
        system = system,
    )

    /**
     * 将本地化输入转回协议值；不能猜测不存在或重复的本地时间。
     *
     * @param value 本地化文本，亦接受明确的 ISO 日期/带偏移时间。
     * @param dateOnly 是否为纯日期（兼容旧调用方）。
     * @param preferences 编辑开始时的显示覆盖。
     * @param system 编辑开始时的系统规则。
     * @return ISO 日期或 UTC 时间；空输入返回空文本，非法输入抛出 [TemporalInputException]。
     */
    fun parse(
        value: String,
        dateOnly: Boolean,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): String = parseTemporal(
        value = value,
        kind = if (dateOnly) TemporalKind.DATE else TemporalKind.DATETIME,
        preferences = preferences,
        system = system,
    )

    /**
     * 按 [TemporalKind] 将权威协议值格式化为本地化展示文本。
     *
     * @param value 协议值文本。
     * @param kind 时间语义类型（`DATE` / `DATETIME` / `TIME`）。
     * @param preferences 本机显示覆盖。
     * @param system 当前系统规则。
     * @return 本地化展示文本；无法解析时原样返回。
     */
    fun formatTemporal(
        value: String,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): String

    /**
     * 按 [TemporalKind] 将本地化或标准 ISO 文本解析为规范协议值。
     *
     * @param value 用户输入文本。
     * @param kind 时间语义类型（`DATE` / `DATETIME` / `TIME`）。
     * @param preferences 编辑开始时的显示覆盖。
     * @param system 编辑开始时的系统规则。
     * @return 规范协议值（`YYYY-MM-DD`、UTC ISO-8601 或 `HH:mm`）；空文本返回空串。
     */
    fun parseTemporal(
        value: String,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): String

    /**
     * 将权威协议值拆解为目标显示时区下的本地公历分段，供 H5 分段输入与可视化面板编辑。
     *
     * @param value 协议值文本。
     * @param kind 时间语义类型。
     * @param preferences 本机显示覆盖。
     * @param system 当前系统规则。
     * @return 解析后的历法分段；空值或无法解析时返回 `null`。
     */
    fun decomposeTemporal(
        value: String,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): CivilDateTimeParts?

    /**
     * 将用户编辑后的历法分段按目标时区与规则合成为权威协议值；`DATETIME` 遇到夏令时缺口或歧义时抛出 [TemporalInputException]。
     *
     * @param parts 编辑后的公历分段。
     * @param kind 时间语义类型。
     * @param preferences 编辑开始时的显示覆盖。
     * @param system 编辑开始时的系统规则。
     * @return 规范协议值文本。
     */
    fun composeTemporal(
        parts: CivilDateTimeParts,
        kind: TemporalKind,
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): String

    /**
     * 返回当前时刻在用户生效时区下的公历分段，供「今天 / 此刻」快捷动作使用。
     *
     * @param preferences 本机显示覆盖。
     * @param system 当前系统规则。
     * @return 当前本地年月日时分秒分段。
     */
    fun currentCivilParts(
        preferences: DateTimePreferences,
        system: SystemDateTimeSettings,
    ): CivilDateTimeParts
}

/** 聚合设备日期时间能力；测试可替换配置位置而保留真实平台格式化实现。 */
data class DateTimeEnvironment(
    /** 地区、时区、日期时间格式化与解析。 */
    val platform: DateTimePlatform,
    /** 与工作区独立的本地配置存储。 */
    val store: DateTimePreferenceStore,
)

/** @return 当前宿主的日期时间与设备偏好实现。 */
expect fun createDateTimeEnvironment(): DateTimeEnvironment

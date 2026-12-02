package com.oruke.tagloom.theme

import kotlinx.serialization.json.Json
import platform.Foundation.NSUserDefaults

/**
 * 创建 Apple 平台本机外观偏好存储，使用 `NSUserDefaults` 独立保存。
 *
 * @return Apple 平台偏好存储实现。
 */
actual fun createAppearancePreferenceStore(): AppearancePreferenceStore = AppleAppearancePreferenceStore()

/** 使用 `NSUserDefaults` 保存与工作区无关的 iOS 外观偏好。 */
private class AppleAppearancePreferenceStore : AppearancePreferenceStore {
    /** 固定持久化键名。 */
    private val key: String = "tagloom.appearance.preferences"

    /** 兼容扩展字段的 JSON 编解码器。 */
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * 读取保存的外观偏好，异常时回退跟随系统。
     *
     * @return 当前外观偏好。
     */
    override suspend fun load(): AppearancePreferences = runCatching {
        val raw = NSUserDefaults.standardUserDefaults.stringForKey(key) ?: "{}"
        json.decodeFromString(AppearancePreferences.serializer(), raw)
    }.getOrDefault(AppearancePreferences())

    /**
     * 写入最新外观偏好。
     *
     * @param preferences 待保存的外观偏好。
     */
    override suspend fun save(preferences: AppearancePreferences) {
        NSUserDefaults.standardUserDefaults.setObject(
            json.encodeToString(AppearancePreferences.serializer(), preferences),
            forKey = key,
        )
    }
}

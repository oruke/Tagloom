package com.oruke.tagloom.theme

import com.oruke.tagloom.workspace.writeWorkspaceRegistryAtomically
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/**
 * 在 JVM 与 Android 设备私有配置目录中原子持久化外观偏好文件，不进入工作区快照。
 *
 * @param file 位于应用私有配置目录下的 `appearance-preferences.json` 路径。
 */
internal class FileAppearancePreferenceStore(
    private val file: Path,
) : AppearancePreferenceStore {
    /** 兼容未来新增字段的宽松 JSON 编解码器。 */
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    /**
     * 读取本机外观偏好文件；不存在或损坏时安全回退默认配置。
     *
     * @return 当前设备外观偏好。
     */
    override suspend fun load(): AppearancePreferences = withContext(Dispatchers.IO) {
        if (!Files.exists(file) || !Files.isRegularFile(file) || Files.isSymbolicLink(file)) {
            return@withContext AppearancePreferences()
        }
        runCatching {
            json.decodeFromString(
                AppearancePreferences.serializer(),
                Files.readString(file, StandardCharsets.UTF_8),
            )
        }.getOrDefault(AppearancePreferences())
    }

    /**
     * 通过临时文件原子替换写入最新外观偏好。
     *
     * @param preferences 待保存的外观偏好。
     */
    override suspend fun save(preferences: AppearancePreferences) {
        withContext(Dispatchers.IO) {
            val encoded = json.encodeToString(AppearancePreferences.serializer(), preferences)
            writeWorkspaceRegistryAtomically(file, encoded.encodeToByteArray())
        }
    }
}

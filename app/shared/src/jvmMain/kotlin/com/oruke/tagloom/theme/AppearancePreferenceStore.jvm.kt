package com.oruke.tagloom.theme

import com.oruke.tagloom.workspace.platformWorkspaceRegistryFile

/**
 * 创建桌面端设备私有外观偏好存储。
 *
 * @return 与工作区目录隔离的本机文件存储实例。
 */
actual fun createAppearancePreferenceStore(): AppearancePreferenceStore =
    FileAppearancePreferenceStore(platformWorkspaceRegistryFile().resolveSibling("appearance-preferences.json"))

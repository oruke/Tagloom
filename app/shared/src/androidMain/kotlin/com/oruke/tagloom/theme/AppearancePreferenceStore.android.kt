package com.oruke.tagloom.theme

import com.oruke.tagloom.workspace.platformWorkspaceRegistryFile

/**
 * 创建 Android 私有目录外观偏好存储，不参与系统自动备份与工作区同步。
 *
 * @return Android 本机文件存储实例。
 */
actual fun createAppearancePreferenceStore(): AppearancePreferenceStore =
    FileAppearancePreferenceStore(platformWorkspaceRegistryFile().resolveSibling("appearance-preferences.json"))

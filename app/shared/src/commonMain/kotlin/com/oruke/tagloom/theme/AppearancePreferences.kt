package com.oruke.tagloom.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable

/**
 * 定义应用界面的浅色、深色与跟随系统主题模式。
 */
@Serializable
enum class ThemeMode {
    /** 跟随当前操作系统的浅色或深色外观设置。 */
    SYSTEM,

    /** 始终使用纯中性浅色外观。 */
    LIGHT,

    /** 始终使用曜石深色外观。 */
    DARK,
}

/**
 * 保存与当前设备绑定的外观显示偏好，不参与工作区加密快照或跨端同步。
 */
@Serializable
data class AppearancePreferences(
    /** 当前设备选定的主题模式，默认跟随系统。 */
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
)

/**
 * 负责加载与持久化本机设备外观偏好的跨平台存储端口。
 */
interface AppearancePreferenceStore {
    /**
     * 读取本机已保存的外观偏好；文件不存在或解析失败时返回默认值。
     *
     * @return 当前设备外观偏好。
     */
    suspend fun load(): AppearancePreferences

    /**
     * 原子保存当前设备外观偏好。
     *
     * @param preferences 待持久化的外观偏好。
     */
    suspend fun save(preferences: AppearancePreferences)
}

/**
 * 创建与当前运行平台对应的设备级外观偏好存储实现。
 *
 * @return 不参与工作区备份或同步的平台偏好存储。
 */
expect fun createAppearancePreferenceStore(): AppearancePreferenceStore

/**
 * 管理本机外观偏好的响应式读取与即时生效切换。
 *
 * @param store 底层本机偏好持久化存储。
 */
class AppearanceSettingsController(
    private val store: AppearancePreferenceStore,
) {
    /** 当前已生效的外观偏好。 */
    var preferences: AppearancePreferences by mutableStateOf(AppearancePreferences())
        private set

    /** 本机配置是否已完成首次加载。 */
    var loaded: Boolean by mutableStateOf(false)
        private set

    /**
     * 在应用启动时加载本机外观偏好，读取异常时安全回退默认跟随系统。
     */
    suspend fun load() {
        preferences = runCatching { store.load() }.getOrDefault(AppearancePreferences())
        loaded = true
    }

    /**
     * 立即切换主题模式并异步持久化至本机配置。
     *
     * @param mode 目标主题模式。
     */
    suspend fun setThemeMode(mode: ThemeMode) {
        val next = preferences.copy(themeMode = mode)
        preferences = next
        runCatching { store.save(next) }
    }
}

/**
 * 向应用子树提供当前设备外观控制器的 CompositionLocal。
 */
internal val LocalAppearanceSettings = compositionLocalOf<AppearanceSettingsController> {
    AppearanceSettingsController(InMemoryAppearancePreferenceStore())
}

/**
 * 在应用根节点挂载并自动加载本机外观偏好，使解锁页与主工作区共享同一主题状态。
 *
 * @param store 可选注入的偏好存储（测试可传入内存实现）。
 * @param content 接收当前解析后是否深色模式的子树内容。
 */
@Composable
internal fun ProvideAppearanceSettings(
    store: AppearancePreferenceStore? = null,
    content: @Composable (darkTheme: Boolean) -> Unit,
) {
    val controller = remember(store) {
        AppearanceSettingsController(store ?: createAppearancePreferenceStore())
    }
    LaunchedEffect(controller) {
        controller.load()
    }
    val systemDark = isSystemInDarkTheme()
    val darkTheme = when (controller.preferences.themeMode) {
        ThemeMode.SYSTEM -> systemDark
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    CompositionLocalProvider(LocalAppearanceSettings provides controller) {
        content(darkTheme)
    }
}

/**
 * 供预览或未注入持久化存储时使用的纯内存外观偏好存储。
 */
internal class InMemoryAppearancePreferenceStore(
    /** 初始外观偏好。 */
    initial: AppearancePreferences = AppearancePreferences(),
) : AppearancePreferenceStore {
    /** 当前内存态偏好值。 */
    private var current: AppearancePreferences = initial

    /**
     * 读取当前内存外观偏好。
     *
     * @return 当前外观偏好。
     */
    override suspend fun load(): AppearancePreferences = current

    /**
     * 更新内存外观偏好。
     *
     * @param preferences 新的外观偏好。
     */
    override suspend fun save(preferences: AppearancePreferences) {
        current = preferences
    }
}

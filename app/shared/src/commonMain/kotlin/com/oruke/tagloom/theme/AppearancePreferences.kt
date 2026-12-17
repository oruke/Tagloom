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
    /** 用户拖拽调整后的左侧导航栏宽度（dp）；为空表示使用默认自适应宽度。 */
    val sidebarWidthDp: Float? = null,
    /** 用户拖拽调整后的右侧 Agent 伴随栏宽度（dp）；为空表示使用默认自适应宽度。 */
    val companionWidthDp: Float? = null,
    /** 用户拖拽调整后的全屏工作台右侧 Diff 审阅面板宽度（dp）；为空表示使用默认自适应宽度。 */
    val hubDiffWidthDp: Float? = null,
    /** 编辑区是否启用宽幅铺满布局；为 `false` 时使用标准居中阅读栏宽度。 */
    val editorFullWidth: Boolean = false,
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

    /**
     * 在拖拽左侧导航栏期间仅更新内存态宽度，保证 60fps 跟手无磁盘抖动。
     *
     * @param widthDp 实时预览宽度（dp）；为空表示重置为默认宽度。
     */
    fun previewSidebarWidth(widthDp: Float?) {
        if (preferences.sidebarWidthDp != widthDp) {
            preferences = preferences.copy(sidebarWidthDp = widthDp)
        }
    }

    /**
     * 拖拽结束或双击重置后将左侧导航栏宽度持久化至本机设备配置。
     *
     * @param widthDp 最终确认宽度（dp）；为空表示恢复默认。
     */
    suspend fun saveSidebarWidth(widthDp: Float?) {
        val next = preferences.copy(sidebarWidthDp = widthDp)
        preferences = next
        runCatching { store.save(next) }
    }

    /**
     * 在拖拽右侧 Agent 伴随栏期间仅更新内存态宽度。
     *
     * @param widthDp 实时预览宽度（dp）；为空表示重置为默认宽度。
     */
    fun previewCompanionWidth(widthDp: Float?) {
        if (preferences.companionWidthDp != widthDp) {
            preferences = preferences.copy(companionWidthDp = widthDp)
        }
    }

    /**
     * 拖拽结束或双击重置后将右侧 Agent 伴随栏宽度持久化至本机设备配置。
     *
     * @param widthDp 最终确认宽度（dp）；为空表示恢复默认。
     */
    suspend fun saveCompanionWidth(widthDp: Float?) {
        val next = preferences.copy(companionWidthDp = widthDp)
        preferences = next
        runCatching { store.save(next) }
    }

    /**
     * 在拖拽全屏工作台右侧 Diff 审阅面板期间仅更新内存态宽度。
     *
     * @param widthDp 实时预览宽度（dp）；为空表示重置为默认宽度。
     */
    fun previewHubDiffWidth(widthDp: Float?) {
        if (preferences.hubDiffWidthDp != widthDp) {
            preferences = preferences.copy(hubDiffWidthDp = widthDp)
        }
    }

    /**
     * 拖拽结束或双击重置后将全屏工作台右侧 Diff 面板宽度持久化至本机设备配置。
     *
     * @param widthDp 最终确认宽度（dp）；为空表示恢复默认。
     */
    suspend fun saveHubDiffWidth(widthDp: Float?) {
        val next = preferences.copy(hubDiffWidthDp = widthDp)
        preferences = next
        runCatching { store.save(next) }
    }

    /**
     * 切换编辑区「标准居中阅读宽度 / 宽幅铺满布局」并即时持久化至本机设备配置。
     *
     * @param fullWidth 为 `true` 时切换宽幅铺满，为 `false` 时恢复标准居中阅读宽度。
     */
    suspend fun setEditorFullWidth(fullWidth: Boolean) {
        if (preferences.editorFullWidth == fullWidth) return
        val next = preferences.copy(editorFullWidth = fullWidth)
        preferences = next
        runCatching { store.save(next) }
    }

    /**
     * 将全部可拖拽分栏宽度重置为自适应默认值并持久化至本机配置。
     */
    suspend fun resetPanelWidths() {
        val next = preferences.copy(
            sidebarWidthDp = null,
            companionWidthDp = null,
            hubDiffWidthDp = null,
        )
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
